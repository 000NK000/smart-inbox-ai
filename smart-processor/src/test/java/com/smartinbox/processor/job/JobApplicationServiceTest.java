package com.smartinbox.processor.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.entity.*;
import com.smartinbox.processor.repository.*;
import com.smartinbox.processor.service.TaskService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties={"spring.cloud.bootstrap.enabled=false","spring.cloud.nacos.discovery.enabled=false","spring.cloud.nacos.config.enabled=false"},showSql=false)
@ContextConfiguration(classes=JobApplicationServiceTest.Config.class)
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class JobApplicationServiceTest {
    @Configuration @EntityScan(basePackageClasses=MailSummary.class) @EnableJpaRepositories(basePackageClasses=MailSummaryRepository.class)
    @Import({JobApplicationService.class,TaskService.class}) static class Config{@Bean ObjectMapper mapper(){return new ObjectMapper().findAndRegisterModules();}}
    @Autowired JobApplicationService service; @Autowired JobApplicationRepository applications; @Autowired JobMailSuggestionRepository suggestions;
    @Autowired JobMailLinkRepository links; @Autowired MailSummaryRepository mails; @Autowired TaskItemRepository tasks;
    @MockBean JobMailAnalyzer analyzer;
    @BeforeEach void clean(){links.deleteAll();suggestions.deleteAll();applications.deleteAll();tasks.deleteAll();mails.deleteAll();}
    JobApplicationService.Input input(String stage,String result,Long version){return new JobApplicationService.Input("Example Inc.","Backend Engineer",stage,result,"Riverton","https://example.com/jobs/1","Keep notes",1700000000000L,1800000000000L,version);}

    private MailSummary receipt(String body) {
        var m=new MailSummary();
        m.setSource("GMAIL");m.setExternalId(UUID.randomUUID().toString());
        m.setOriginalSubject("Thank you for applying to Example");
        m.setContent(body);m.setSender("Example Recruiting");
        m.setCreatedTime(LocalDateTime.now().minusMinutes(5));
        return mails.saveAndFlush(m);
    }
    private JobMailAnalyzer.Analysis confirmation(String location) {
        return new JobMailAnalyzer.Analysis(true,"Example","Backend Engineer","APPLIED","",
            "确认收到申请","Thank you for applying to Example",List.of(),location);
    }

    @Test void autoImportsOnceAndDoesNotRecreateAfterUnlinkOrDelete() throws Exception {
        var mail = receipt("Backend Engineer in Riverton. Job ID: 32145");
        org.mockito.Mockito.when(analyzer.analyze(org.mockito.ArgumentMatchers.any())).thenReturn(confirmation("Riverton"));
        service.checkReceipts();
        service.checkReceipts();
        var entry=service.overview().applications().get(0);
        assertEquals("Example",entry.company());assertEquals("Backend Engineer",entry.role());
        assertEquals("APPLIED",entry.stage());assertEquals("Riverton",entry.location());
        assertEquals(mail.getCreatedTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),entry.appliedAt());
        assertEquals(1,entry.linkedMails().size());assertTrue(service.overview().suggestions().isEmpty());
        var unlinked=service.unlinkMail(entry.id(),mail.getId(),entry.version());
        service.checkReceipts();
        assertTrue(service.overview().applications().get(0).linkedMails().isEmpty());
        service.delete(entry.id(),unlinked.version());
        service.checkReceipts();
        assertEquals(0,applications.count());
    }

    @Test void repeatedReceiptsAttachWithoutResettingManualFieldsOrStage() throws Exception {
        var old=service.create(input("INTERVIEW",null,null));
        receipt("Backend Engineer, Riverton");receipt("Backend Engineer, Riverton");
        org.mockito.Mockito.when(analyzer.analyze(org.mockito.ArgumentMatchers.any())).thenReturn(confirmation("Riverton"));
        service.checkReceipts();
        var all=service.overview().applications();
        assertEquals(1,all.size());assertEquals(2,all.get(0).linkedMails().size());
        assertEquals("INTERVIEW",all.get(0).stage());assertEquals(old.notes(),all.get(0).notes());
        assertEquals(old.appliedAt(),all.get(0).appliedAt());
    }

    @Test void distinguishesDifferentRequisitionsAndDoesNotGuessBetweenLocations() throws Exception {
        receipt("Backend Engineer, Riverton. Req ID R-4301");receipt("Backend Engineer, Riverton. Req ID R-4302");
        receipt("Backend Engineer, Toronto. Req ID R-4303");receipt("Backend Engineer. Req ID R-4301");
        receipt("Backend Engineer");
        org.mockito.Mockito.when(analyzer.analyze(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> {
            String body=((MailSummary)i.getArgument(0)).getContent();
            return confirmation(body.contains("Toronto")?"Toronto":"Riverton");
        });
        service.checkReceipts();
        assertEquals(3,applications.count());assertEquals(4,links.count());
        assertEquals(1,service.overview().suggestions().size());
    }

    @Test void temporaryFailureRetriesAndUnverifiedCompanyStaysOutOfTable() throws Exception {
        receipt("Backend Engineer");
        org.mockito.Mockito.when(analyzer.analyze(org.mockito.ArgumentMatchers.any()))
            .thenThrow(new IllegalStateException()).thenReturn(confirmation("Imaginary"));
        service.checkReceipts();assertEquals(0,applications.count());
        service.checkReceipts();assertEquals(1,applications.count());
        assertEquals("",service.overview().applications().get(0).location());
        receipt("Another role");
        service.checkReceipts();assertEquals(1,applications.count());
        assertEquals(1,service.overview().suggestions().size());
    }

    @Test void createUpdateAndStaleWriteProtectionPreservePipelineData(){
        var created=service.create(input("PREPARING",null,null));assertEquals(0L,created.version());assertEquals(1L,service.overview().stageCounts().get("PREPARING"));
        var updated=service.update(created.id(),input("APPLIED",null,created.version()));assertEquals("APPLIED",updated.stage());assertEquals(1L,updated.version());
        ResponseStatusException stale=assertThrows(ResponseStatusException.class,()->service.update(created.id(),input("INTERVIEW",null,0L)));assertEquals(409,stale.getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->service.create(input("RESULT",null,null)));
    }

    @Test void confirmedInterviewLinksMailAdvancesStageAndCreatesOnlySelectedTasks() throws Exception {
        var application=service.create(input("APPLIED",null,null));
        var mail=new MailSummary();mail.setSource("OUTLOOK");mail.setExternalId("job-mail-1");mail.setSubject("Interview invitation");mail.setOriginalSubject("Interview invitation");mail.setSender("Recruiting");mail.setContent("We invite you to an interview.");mail.setCreatedTime(LocalDateTime.now());mail=mails.saveAndFlush(mail);
        var suggestion=new JobMailSuggestion();suggestion.setMailId(mail.getId());suggestion.setFingerprint("abcdefabcdefabcd");suggestion.setRecruitment(true);suggestion.setCompany("Example Inc.");suggestion.setRole("Backend Engineer");suggestion.setSuggestedStage("INTERVIEW");suggestion.setSuggestedResult("");suggestion.setSummaryChinese("公司邀请你参加面试。");suggestion.setEvidence("We invite you to an interview.");suggestion.setPreparationsJson("[{\"title\":\"确认面试安排\",\"details\":\"核对时间与会议入口。\",\"priority\":\"HIGH\"},{\"title\":\"准备岗位案例\",\"details\":\"整理项目经历。\",\"priority\":\"NORMAL\"}]");suggestion.setStatus("OPEN");suggestion.setAnalyzedAt(Instant.now());suggestion=suggestions.saveAndFlush(suggestion);
        var applied=service.applySuggestion(mail.getId(),new JobApplicationService.ApplyInput(application.id(),application.version(),suggestion.getVersion(),List.of(0)));
        assertEquals("INTERVIEW",applied.application().stage());assertEquals(1,applied.tasksCreated());assertEquals(1,applied.application().linkedMails().size());assertEquals(mail.getId(),applied.application().linkedMails().get(0).id());
        var task=tasks.findAll().get(0);assertEquals("确认面试安排",task.getText());assertEquals(mail.getId(),task.getSourceMailId());assertTrue(task.getSourceSuggestionId().startsWith("job:"));
        assertEquals("APPLIED",suggestions.findById(mail.getId()).orElseThrow().getStatus());
    }
}
