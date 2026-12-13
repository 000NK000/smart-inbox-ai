package com.smartinbox.processor.controller;

import com.smartinbox.processor.service.DailyReportService;
import com.smartinbox.processor.mail.DailyMailDigest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyBriefControllerTest {
    @Test void openingIsReadOnlyAndRefreshIsExplicit() {
        var reports = mock(DailyReportService.class);
        var mail = mock(DailyMailDigest.class);
        var controller = new DailyBriefController(mail,reports);
        var status = new DailyReportService.Status("BUILDING",0,10,null);
        when(reports.current()).thenReturn(status);
        assertSame(status,controller.report(null).getBody());
        assertEquals("no-store", controller.report(new DailyBriefController.Request(false,null,null,null)).getHeaders().getCacheControl());
        verify(reports,never()).refresh();
        verifyNoInteractions(mail);
        controller.report(new DailyBriefController.Request(true,null,null,null));
        verify(reports).refresh();
    }

    @Test void choicesAreIndependentOfGenerationAndRequireAnIssueAndId() {
        var reports = mock(DailyReportService.class);
        var mail = mock(DailyMailDigest.class);
        var controller = new DailyBriefController(mail,reports);
        var issue = java.time.LocalDate.of(2026,12,12);
        var keep = com.smartinbox.processor.service.DailyBriefChoices.Action.KEEP;
        assertEquals(400,controller.report(new DailyBriefController.Request(false,keep,"mail-2",null)).getStatusCode().value());
        assertEquals(400,controller.report(new DailyBriefController.Request(true,keep,"mail-2",issue)).getStatusCode().value());
        verifyNoInteractions(reports);
        controller.report(new DailyBriefController.Request(false,keep,"mail-2",issue));
        verify(reports).change(issue,"mail-2",keep);
        verifyNoMoreInteractions(reports);
        verifyNoInteractions(mail);
    }
}
