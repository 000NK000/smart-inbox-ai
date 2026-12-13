package com.smartinbox.processor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.service.DailyReportService.Line;
import com.smartinbox.processor.service.DailyReportService.Report;
import com.smartinbox.processor.stocks.StockSecretStore;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;

/** Store user choices separately from the replaceable AI cache. Never accept a snapshot from a client. */
public final class DailyBriefChoices {
    public enum Action { KEEP, DELETE }
    private static final String FILE = "brief-choices-v1";
    private record Saved(Map<String,Line> kept, LocalDate issue, Set<String> hidden) {}
    private final StockSecretStore store;
    private final ObjectMapper mapper;
    private Saved saved;

    DailyBriefChoices(StockSecretStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    private Saved load() {
        if (saved == null) {
            saved = store.read(FILE).map(data -> mapper.convertValue(data.get("choices"), Saved.class))
                .orElseGet(() -> new Saved(Map.of(), null, Set.of()));
        }
        return saved;
    }

    private static String key(Line line, LocalDate date) {
        if (line.taskId() != null) return "task-" + line.taskId();
        if (line.mailId() != null) return "mail-" + line.mailId();
        // Retaining yesterday's forecast must not suppress today's forecast.
        return "weather-" + date;
    }

    // v1 already stores deleted IDs. Carry only mail IDs across issues so existing
    // deletions take effect immediately, without rewriting the encrypted file.
    private boolean hidden(Saved data, LocalDate issue, String id) {
        return data.hidden().contains(id) && (id.startsWith("mail-") || issue.equals(data.issue()));
    }

    synchronized boolean dismissedMail(Long mailId) {
        return mailId != null && load().hidden().contains("mail-" + mailId);
    }

    synchronized Report view(Report report) {
        if (report == null) return null;
        var data = load();
        var lines = new LinkedHashMap<String,Line>();
        for (var line : report.lines()) {
            String id = key(line,report.date());
            if (hidden(data, report.issue(), id)) continue;
            Line pin = data.kept().get(id);
            lines.put(id,line.tag(id, pin == null ? null : pin.keptOn(),false));
        }
        for (var pin : data.kept().values()) {
            if (!hidden(data, report.issue(), pin.itemId())) lines.putIfAbsent(pin.itemId(),pin);
        }
        return new Report(report.date(),report.generatedAt(),report.zone(),report.scanned(),report.withBody(),
                report.weatherAvailable(),List.copyOf(lines.values()),report.issue());
    }

    synchronized void change(Report raw, LocalDate issue, String id, Action action) {
        if (raw == null || !raw.issue().equals(issue)) throw stale();
        var data = load();
        var kept = new LinkedHashMap<>(data.kept());
        var hidden = new HashSet<>(data.hidden());
        if (!issue.equals(data.issue())) hidden.removeIf(key -> !key.startsWith("mail-"));
        if (action == Action.DELETE && hidden.contains(id)) return;
        var row = view(raw).lines().stream().filter(line -> line.itemId().equals(id)).findFirst()
            .orElseThrow(DailyBriefChoices::stale);
        if (action == Action.KEEP) {
            if (kept.containsKey(id)) return;
            kept.put(id,row.tag(id,raw.date(),true));
        } else {
            kept.remove(id);
            hidden.add(id);
        }
        var next = new Saved(kept,issue,hidden);
        store.write(FILE,Map.of("choices",next));
        saved = next;
    }

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"Brief item is no longer current");
    }
}
