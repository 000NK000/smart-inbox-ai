package com.smartinbox.processor.controller;

import com.smartinbox.processor.mail.DailyMailDigest;
import com.smartinbox.processor.service.DailyReportService;
import com.smartinbox.processor.service.DailyBriefChoices.Action;
import java.time.LocalDate;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value = "/api/mails/daily-brief", produces = "application/json")
public class DailyBriefController {
    private final DailyMailDigest mail;
    private final DailyReportService reports;

    public DailyBriefController(DailyMailDigest mail, DailyReportService reports) {
        this.mail = mail;
        this.reports = reports;
    }

    @PostMapping
    public ResponseEntity<DailyMailDigest.Digest> scan() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mail.scan());
    }

    public record Request(boolean refresh, Action action, String itemId, LocalDate issue) {}

    @PostMapping("/analysis")
    public ResponseEntity<DailyReportService.Status> report(@RequestBody(required=false) Request request) {
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (request == null) return response.body(reports.current());
        if (request.action()!=null || request.itemId()!=null || request.issue()!=null) {
            if (request.refresh() || request.action()==null || request.itemId()==null || request.issue()==null)
                return ResponseEntity.badRequest().build();
            return response.body(reports.change(request.issue(),request.itemId(),request.action()));
        }
        return response.body(request.refresh() ? reports.refresh() : reports.current());
    }
}
