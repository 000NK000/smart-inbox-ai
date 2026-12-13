package com.smartinbox.processor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.smartinbox.processor.controller.DashboardController;
import com.smartinbox.processor.entity.TaskItem;
import com.smartinbox.processor.mail.DailyMailDigest;
import com.smartinbox.processor.repository.AppPreferenceRepository;
import com.smartinbox.processor.stocks.StockSecretStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyReportServiceTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final DailyMailDigest mail = mock(DailyMailDigest.class);
    private final TaskService tasks = mock(TaskService.class);
    private final AiService ai = mock(AiService.class);
    private final DashboardController weather = mock(DashboardController.class);
    private final AppPreferenceRepository prefs = mock(AppPreferenceRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-13T01:30:00Z"),ZoneId.of("America/Toronto"));
    @TempDir Path temp;
    private DailyReportService service;
    private DailyReportService create(Clock time) {
        return new DailyReportService(mail,tasks,ai,weather,prefs,json,time,new StockSecretStore(temp.toString(),json));
    }
    @BeforeEach void prepare() {
        service = create(clock);
        when(mail.forReport()).thenReturn(material(List.of()));
        when(tasks.list()).thenReturn(List.of());
    }
    @AfterEach void stop() { service.close(); }

    private DailyMailDigest.Material material(List<DailyMailDigest.Entry> entries) {
        return new DailyMailDigest.Material(new DailyMailDigest.Digest(entries.size(),entries.size(),0,0,entries),
            Map.of(1L,"Bring your ID",2L,"邮件".repeat(1200)));
    }
    private DailyMailDigest.Entry message(long id,int score,boolean read) {
        return new DailyMailDigest.Entry(id,"Meeting","GMAIL","Example",LocalDateTime.now(clock),read,false,
                "UPDATE","Meeting tomorrow","Bring ID",score);
    }
    private TaskItem task(String id,Long source,Long due) {
        var item = new TaskItem();
        item.setId(id);
        item.setText("Slides");
        item.setDueAt(due);
        item.setSourceMailId(source);
        return item;
    }

    @Test void sortsByLocalDayPreservesBothLinksAndFiltersCompletedReadAndDeferred() {
        var done = task("done",3L,null);
        done.setStatus("COMPLETED");
        var rows = DailyReportService.sources(ZonedDateTime.now(clock),
            List.of(done,task("today",1L,clock.millis()+3600000),task("late",null,clock.millis()-86400000),
                task("later",null,clock.millis()+86400000),task("any",null,null)),
            material(List.of(message(1,80,false),message(2,75,false),message(3,70,false),message(4,90,true),
                message(5,0,false),message(6,10,false))),"晴");
        assertEquals(List.of("TODAY","WEATHER","MAIL","OVERDUE","UPCOMING","UNDATED","REVIEW"),
                rows.stream().map(DailyReportService.Source::group).toList());
        assertEquals("today",rows.get(0).taskId());
        assertEquals(1L,rows.get(0).mailId());
        assertEquals("Bring your ID",rows.get(0).facts().get("relatedMail"));
        assertEquals(2L,rows.get(2).mailId());
        assertTrue(DailyReportService.estimate(rows.get(2).facts())<=1850);
    }

    @Test void supplyBriefBeforeOpeningAndReuseUnchangedResults() throws Exception {
        var item = task("a",null,null);
        when(tasks.list()).thenReturn(List.of(item));
        when(ai.dailyBrief(any())).thenReturn(json.createObjectNode().put("S1","准备汇报幻灯片。"));
        assertNull(service.current().report());
        verifyNoInteractions(ai);
        service.generate();
        var first = service.current();
        assertEquals("READY",first.state());
        assertEquals("a",first.report().lines().get(0).taskId());
        assertEquals("准备汇报幻灯片。",first.report().lines().get(0).text());
        assertFalse(first.report().weatherAvailable());
        service.generate();
        assertEquals(first.report(),service.current().report());
        verify(ai,times(1)).dailyBrief(any());
        item.setNotes("changed");
        service.generate();
        verify(ai,times(2)).dailyBrief(any());
        item.setStatus("COMPLETED");
        service.generate();
        assertTrue(service.current().report().lines().isEmpty());
    }

    @Test void retriesOnlyMissingIdsAndNeverAcceptsGeneratedLinksOrSkipsForRequiredItems() throws Exception {
        when(tasks.list()).thenReturn(List.of(task("a",null,null),task("b",null,null)));
        when(ai.dailyBrief(any())).thenReturn(json.createObjectNode().put("S2","检查第二份材料。").put("S1","略"),
                json.createObjectNode().put("S1","外部链接 https://example.com"),
                json.createObjectNode().put("S1","检查第一份材料。"));
        service.generate();
        assertEquals("FAILED",service.current().state());
        assertEquals(1,service.current().completed());
        service.generate();
        var lines = service.current().report().lines();
        assertEquals("检查第一份材料。",lines.get(0).text());
        assertEquals("b",lines.get(1).taskId());
        assertEquals("检查第二份材料。",lines.get(1).text());
        assertEquals("READY",service.current().state());
        verify(ai,times(3)).dailyBrief(any());
    }

    @Test void reinstatesEncryptedReportAcrossMidnightBeforeTheNextIssue() throws Exception {
        when(mail.forReport()).thenReturn(material(List.of(message(1,90,false),message(2,15,false))));
        when(ai.dailyBrief(any())).thenReturn(json.createObjectNode().put("S1","请携带有效证件。"),
            json.createObjectNode().put("S1","略"));
        service.generate();
        assertEquals("READY",service.current().state());
        assertEquals(1,service.current().report().lines().size());
        var stored = java.nio.file.Files.readAllBytes(temp.resolve("daily-v1.enc"));
        assertFalse(new String(stored,java.nio.charset.StandardCharsets.UTF_8).contains("请携带有效证件"));
        var restarted = create(clock);
        var tomorrow = create(Clock.offset(clock,Duration.ofHours(6)));
        try {
            restarted.restore();
            assertEquals(service.current().report(),restarted.current().report());
            restarted.generate();
            verify(ai,times(2)).dailyBrief(any());
            tomorrow.restore();
            assertEquals(service.current().report(),tomorrow.current().report());
            tomorrow.checkSchedule();
            verify(ai,times(2)).dailyBrief(any());
        } finally { restarted.close(); tomorrow.close(); }
    }

    @Test void scheduledOnceAtNineOrWhenResumingAfterNineIncludingDst() throws Exception {
        var zone = clock.getZone();
        var start = Instant.parse("2026-03-07T22:00:00Z");
        var yesterday = create(Clock.fixed(start,zone));
        var early = create(Clock.fixed(Instant.parse("2026-03-08T12:59:59Z"),zone));
        var nine = create(Clock.fixed(Instant.parse("2026-03-08T13:00:00Z"),zone));
        var late = create(Clock.fixed(Instant.parse("2026-03-09T18:00:00Z"),zone));
        var again = create(Clock.fixed(Instant.parse("2026-03-09T21:00:00Z"),zone));
        try {
            yesterday.checkSchedule();
            yesterday.checkSchedule();
            verify(mail,times(1)).forReport();
            early.restore();
            early.checkSchedule();
            assertEquals(LocalDate.parse("2026-03-07"),early.current().report().issue());
            verify(mail,times(1)).forReport();
            nine.restore();
            nine.checkSchedule();
            nine.checkSchedule();
            assertEquals(LocalDate.parse("2026-03-08"),nine.current().report().issue());
            verify(mail,times(2)).forReport();
            late.restore();
            late.checkSchedule();
            assertEquals(LocalDate.parse("2026-03-09"),late.current().report().issue());
            again.restore();
            again.checkSchedule();
            verify(mail,times(3)).forReport();
        } finally { yesterday.close(); early.close(); nine.close(); late.close(); again.close(); }
    }

    @Test void keepsAcrossRestartAndSourceExpiryAndPermanentlyDismissesMail() throws Exception {
        var item = task("1",null,null);
        when(mail.forReport()).thenReturn(material(List.of(message(1,90,false))));
        when(tasks.list()).thenReturn(List.of(item));
        when(ai.dailyBrief(any())).thenAnswer(invocation -> json.createObjectNode().put("S1","第一条报告。").put("S2","第二条报告。"));
        service.generate();
        var issue = service.current().report().issue();
        var keep = DailyBriefChoices.Action.KEEP;
        var remove = DailyBriefChoices.Action.DELETE;
        service.change(issue,"task-1",keep);
        service.change(issue,"mail-1",remove);
        service.generate();
        assertEquals(1,service.current().report().lines().size());
        assertEquals(issue,service.current().report().lines().get(0).keptOn());
        var early = create(Clock.offset(clock,Duration.ofHours(10)));
        var tomorrow = create(Clock.offset(clock,Duration.ofDays(1)));
        var later = create(Clock.offset(clock,Duration.ofDays(2)));
        try {
            early.restore();
            early.checkSchedule();
            assertEquals(service.current(),early.current());
            item.setStatus("COMPLETED");
            tomorrow.restore();
            tomorrow.checkSchedule();
            var report = tomorrow.current().report();
            assertEquals(1,report.lines().size());
            assertEquals("task-1",report.lines().get(0).itemId());
            assertTrue(report.lines().get(0).archived());
            assertEquals(issue,report.lines().get(0).keptOn());
            assertEquals(0,tomorrow.current().total(), "Dismissed mail is not sent back for analysis");
            assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> tomorrow.change(issue,"task-1",remove));
            assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> tomorrow.change(report.issue(),"mail-55",keep));
            tomorrow.change(report.issue(),"task-1",remove);
            later.restore();
            later.checkSchedule();
            assertTrue(later.current().report().lines().isEmpty());
            assertEquals("COMPLETED",item.getStatus());
            verify(tasks,atLeastOnce()).list();
            verifyNoMoreInteractions(tasks);
        } finally { early.close(); tomorrow.close(); later.close(); }
    }

    @Test void deletingKeptMailDoesNotHideNewMailWithSameSubjectOrLinkedTask() {
        var store = new StockSecretStore(temp.toString(),json);
        var choices = new DailyBriefChoices(store,json);
        var day = LocalDate.now(clock);
        var old = new DailyReportService.Line("MAIL","Update","First",null,7L,null,null,null,null,null,null,false);
        var other = new DailyReportService.Line("REVIEW","Update","Second",null,8L,null,null,null,null,null,null,false);
        var task = new DailyReportService.Line("TODAY","Update","Action","7",7L,null,null,null,null,null,null,false);
        var current = new DailyReportService.Report(day,clock.instant(),"UTC",2,2,false,List.of(old,task),day);
        choices.change(current,day,"mail-7",DailyBriefChoices.Action.KEEP);
        choices.change(current,day,"mail-7",DailyBriefChoices.Action.DELETE);
        choices.change(current,day,"task-7",DailyBriefChoices.Action.DELETE);
        assertTrue(choices.view(current).lines().isEmpty());
        var next = new DailyReportService.Report(day.plusDays(1),clock.instant(),"UTC",2,2,false,
            List.of(old,other,task),day.plusDays(1));
        var restored = new DailyBriefChoices(store,json);
        assertEquals(List.of("mail-8","task-7"),restored.view(next).lines().stream()
            .map(DailyReportService.Line::itemId).toList());
    }

    @Test void keptWeatherHasItsOwnDateAndCanBeDeletedIndependently() {
        var choices = new DailyBriefChoices(new StockSecretStore(temp.toString(),json),json);
        LocalDate today = LocalDate.now(clock);
        var weatherLine = new DailyReportService.Line("WEATHER","今日天气","请带伞。",null,null,null,null,null,null,null,null,false);
        var current = new DailyReportService.Report(today,clock.instant(),"UTC",0,0,true,List.of(weatherLine),today);
        choices.change(current,today,"weather-"+today,DailyBriefChoices.Action.KEEP);
        var date = today.plusDays(1);
        var next = new DailyReportService.Report(date,clock.instant(),"UTC",0,0,true,List.of(weatherLine),date);
        assertEquals(2,choices.view(next).lines().size());
        choices.change(next,date,"weather-"+today,DailyBriefChoices.Action.DELETE);
        assertEquals("weather-"+date,choices.view(next).lines().get(0).itemId());
        assertEquals(1,choices.view(next).lines().size());
    }

    @Test void usesOnlyFreshWeatherForTheRestOfToday() throws Exception {
        when(weather.weather(anyDouble(),anyDouble())).thenReturn(json.readTree("""
                {"timezone":"America/Toronto","current":{"time":"2026-12-12T20:15","temperature_2m":2.2},
                 "hourly":{"time":["2026-12-12T19:00","2026-12-12T21:00","2026-12-13T04:00"],
                 "precipitation_probability":[75,40,80]}}
                """));
        when(ai.dailyBrief(any())).thenAnswer(call -> {
            String facts = json.writeValueAsString(call.getArgument(0,Object.class));
            assertTrue(facts.contains("40%"));
            assertFalse(facts.contains("80%") || facts.contains("75%"));
            return json.createObjectNode().put("S1","今晚外出请带伞。");
        });
        service.generate();
        assertTrue(service.current().report().weatherAvailable());
        assertEquals("WEATHER", service.current().report().lines().get(0).group());
    }
}
