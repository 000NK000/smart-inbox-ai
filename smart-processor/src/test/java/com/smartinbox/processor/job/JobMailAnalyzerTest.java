package com.smartinbox.processor.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.entity.MailSummary;
import com.smartinbox.processor.service.AiService;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JobMailAnalyzerTest {
    final AiService ai=mock(AiService.class);
    final JobMailAnalyzer analyzer=new JobMailAnalyzer(ai);
    final ObjectMapper mapper=new ObjectMapper();
    MailSummary mail(String subject,String body){MailSummary m=new MailSummary();m.setId(7L);m.setSubject(subject);m.setOriginalSubject(subject);m.setSender("Recruiting <jobs@example.com>");m.setContent(body);m.setSummary(body);m.setCreatedTime(LocalDateTime.now());return m;}

    @Test void extractsEvidencedInterviewAndChinesePreparationItems() throws Exception {
        var response=mapper.readTree("""
          {"recruitment":true,"company":"Example","role":"Software Engineer","stage":"INTERVIEW","result":"","summaryChinese":"公司邀请你参加软件工程师岗位面试。","evidenceLine":1,"preparations":[{"title":"确认面试安排","details":"核对时间、时区和会议入口。","priority":"HIGH"}]}
        """);
        when(ai.analyzeJobMail(anyString(),anyString(),anyString(),anyList())).thenReturn(response);
        var result=analyzer.analyze(mail("Interview invitation","We would like to invite you to an interview next week."));
        assertTrue(result.recruitment());assertEquals("INTERVIEW",result.stage());assertEquals("We would like to invite you to an interview next week.",result.evidence());assertEquals("确认面试安排",result.preparations().get(0).title());
    }

    @Test void rejectsInventedEvidenceAndInvalidResultStage() throws Exception {
        when(ai.analyzeJobMail(anyString(),anyString(),anyString(),anyList())).thenReturn(mapper.readTree("""
          {"recruitment":true,"company":"X","role":"Y","stage":"INTERVIEW","result":"OFFER","summaryChinese":"收到面试邀请。","evidenceLine":99,"preparations":[]}
        """));
        assertThrows(IllegalStateException.class,()->analyzer.analyze(mail("Interview","Invitation")));
    }

    @Test void onlyImportsGroundedReceiptsAndParsesTheSubmissionTime() throws Exception {
        when(ai.analyzeJobMail(anyString(),anyString(),anyString(),anyList())).thenReturn(mapper.readTree("""
          {"recruitment":true,"company":"Example","role":"Software Engineer","location":"Ottawa","stage":"APPLIED","result":"","summaryChinese":"公司确认收到申请。","evidenceLine":1,"preparations":[]}
        """));
        var item=mail("Application received","We have received your application for Software Engineer in Ottawa. Submitted on December 8, 2026 9:32 PM");
        item.setCreatedTime(LocalDateTime.of(2026,12,9,1,15));
        var result=analyzer.analyze(item);
        var verified=JobReceipt.verify(item,result).orElseThrow();
        assertEquals("Ottawa",verified.location());
        assertEquals(LocalDateTime.of(2026,12,8,21,32).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),verified.appliedAt());
        assertTrue(JobReceipt.verify(mail("Application received","Your application for a different position"),result).isEmpty());
        assertTrue(JobReceipt.verify(mail("Interview invitation","Thanks for applying to Example for Software Engineer"),result).isEmpty());
        assertTrue(JobReceipt.verify(mail("Thank you for applying","Software Engineer. We will not be moving forward with your application."),result).isEmpty());
        assertTrue(JobReceipt.verify(mail("Thank you for applying","Software Engineer. Please complete your online assessment."),result).isEmpty());
        assertTrue(JobReceipt.verify(mail("Application received","Example Software Engineer"),new JobMailAnalyzer.Analysis(
            true,"Fictional","Software Engineer","APPLIED","","确认","",java.util.List.of(),"")).isEmpty());
    }

    @Test void recognizesChineseReceiptAndNeverUsesAnUnrelatedDeadline() {
        var item=mail("简历投递成功","星海科技已收到您申请的后端工程师岗位，工作地点：上海。截止日期：2026-12-30");
        var result=new JobMailAnalyzer.Analysis(true,"星海科技","后端工程师","APPLIED","","已收到","",java.util.List.of(),"上海");
        var receipt=JobReceipt.verify(item,result).orElseThrow();
        assertEquals("上海",receipt.location());
        assertEquals(item.getCreatedTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),receipt.appliedAt());
    }

    @Test void filtersGenericJobAlertsBeforeCallingAi() {
        assertFalse(analyzer.likely(mail("Your weekly job alert","Recommended jobs for you")));
        assertTrue(analyzer.likely(mail("Application update: coding assessment","Please complete the online test")));
        verifyNoInteractions(ai);
    }
}
