package com.smartinbox.processor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.controller.DashboardController;
import com.smartinbox.processor.entity.TaskItem;
import com.smartinbox.processor.mail.DailyMailDigest;
import com.smartinbox.processor.repository.AppPreferenceRepository;
import com.smartinbox.processor.stocks.StockSecretStore;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** Only the background worker calls the model. Reading a report never starts a job. */
@Service
public class DailyReportService {
    public record Line(String group, String title, String text, String taskId, Long mailId, Long dueAt,
                       String priority, LocalDateTime receivedAt, String reason, String itemId,
                       LocalDate keptOn, boolean archived) {
        Line tag(String id, LocalDate kept, boolean snapshot) {
            return new Line(group,title,text,taskId,mailId,dueAt,priority,receivedAt,reason,id,kept,snapshot);
        }
    }
    public record Report(LocalDate date, Instant generatedAt, String zone, int scanned, int withBody,
                         boolean weatherAvailable, List<Line> lines, LocalDate issue) {}
    public record Status(String state, int completed, int total, Report report) {}
    record Source(String group, String title, String taskId, Long mailId, Long dueAt,
                  String priority, LocalDateTime receivedAt, String reason, Map<String,String> facts) {}
    private record City(String name, double lat, double lon) {}
    private static final Map<String,City> CITIES = Map.of(
        "waterloo", new City("滑铁卢",43.4643,-80.5204), "ithaca", new City("伊萨卡",42.4406,-76.4966),
        "beijing", new City("北京",39.9042,116.4074), "toronto", new City("多伦多",43.6532,-79.3832),
        "new-york", new City("纽约",40.7128,-74.0060));
    private static final Pattern UNSAFE = Pattern.compile("(?i)https?://|www\\.|mailto:|[<>]|\\bS[0-9]+\\b|[^\\s]+@[^\\s]+\\.");
    private static final String CACHE = "daily-v1";
    private final DailyMailDigest mail;
    private final TaskService tasks;
    private final AiService ai;
    private final DashboardController weather;
    private final AppPreferenceRepository preferences;
    private final StockSecretStore cache;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final DailyBriefChoices choices;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "daily-report");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile Status status = new Status("BUILDING",0,0,null);
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DailyReportService.class);
    private final Map<String,String> summaries = new HashMap<>();
    private volatile Instant lastAttempt;
    private String publishedKey;
    private int failedItems;

    @org.springframework.beans.factory.annotation.Autowired
    public DailyReportService(DailyMailDigest mail, TaskService tasks, AiService ai, DashboardController weather,
                              AppPreferenceRepository preferences, ObjectMapper mapper) {
        this(mail,tasks,ai,weather,preferences,mapper,Clock.systemDefaultZone(),
            new StockSecretStore(Path.of(System.getProperty("user.home"),".smart-inbox","daily-report").toString(), mapper));
    }

    DailyReportService(DailyMailDigest mail, TaskService tasks, AiService ai, DashboardController weather,
                       AppPreferenceRepository preferences, ObjectMapper mapper, Clock clock, StockSecretStore cache) {
        this.mail=mail; this.tasks=tasks; this.ai=ai; this.weather=weather; this.preferences=preferences;
        this.mapper=mapper; this.clock=clock; this.cache=cache;
        this.choices = new DailyBriefChoices(cache,mapper);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        worker.execute(this::restore);
        // Check wall time, not elapsed 24-hour periods. Covers sleep, DST and a missed 09:00 launch.
        worker.scheduleWithFixedDelay(this::checkSchedule, 1, 5, TimeUnit.SECONDS);
    }
    @PreDestroy public void close() { worker.shutdownNow(); }

    static LocalDate issueAt(ZonedDateTime now) {
        return now.getHour() < 9 ? now.toLocalDate().minusDays(1) : now.toLocalDate();
    }

    void checkSchedule() {
        if (busy.get()) return;
        var now = ZonedDateTime.now(clock);
        var issue = issueAt(now);
        var snapshot = status;
        if ("READY".equals(snapshot.state()) && snapshot.report()!=null && issue.equals(snapshot.report().issue())) return;
        if ("FAILED".equals(snapshot.state()) && lastAttempt != null && lastAttempt.plusSeconds(180).isAfter(clock.instant())
                && issue.equals(issueAt(lastAttempt.atZone(clock.getZone())))) return;
        if (busy.compareAndSet(false,true)) generate();
    }

    public Status current() {
        var snapshot = status;
        return new Status(snapshot.state(),snapshot.completed(),snapshot.total(),choices.view(snapshot.report()));
    }

    public Status change(LocalDate issue, String itemId, DailyBriefChoices.Action action) {
        choices.change(status.report(),issue,itemId,Objects.requireNonNull(action));
        return current();
    }

    public synchronized Status refresh() {
        if (lastAttempt != null && lastAttempt.plusSeconds(15).isAfter(clock.instant())) return current();
        if (busy.compareAndSet(false,true)) {
            status = new Status("BUILDING",0,0,status.report());
            worker.execute(this::generate);
        }
        return current();
    }

    void restore() {
        try {
            var saved = cache.read(CACHE).orElseThrow();
            var now = ZonedDateTime.now(clock);
            int savedCount = 0;
            if (saved.get("summaries") instanceof Map<?,?> map) {
                savedCount = map.size();
                if (now.toLocalDate().toString().equals(saved.get("day")))
                    map.forEach((key,value) -> { if (value instanceof String s) summaries.put(key.toString(), s); });
            }
            var report = mapper.convertValue(saved.get("report"), Report.class);
            if (report == null) return;
            // Upgrade a pre-schedule snapshot using its generation time.
            if (report.issue()==null) report = new Report(report.date(),report.generatedAt(),report.zone(),report.scanned(),
                report.withBody(),report.weatherAvailable(),report.lines(),issueAt(report.generatedAt().atZone(clock.getZone())));
            publishedKey = (String)saved.get("key");
            boolean complete = Boolean.TRUE.equals(saved.get("complete"))
                    || (!saved.containsKey("complete") && publishedKey!=null);
            boolean ready = complete && report.issue().equals(issueAt(now));
            status = new Status(ready ? "READY" : "BUILDING",savedCount,savedCount,report);
        } catch (Exception ignored) { /* Absent or unreadable. Rebuild from original sources. */ }
    }

    private void save(LocalDate day) {
        try {
            var data = new HashMap<String,Object>();
            data.put("day",day.toString());
            data.put("summaries",summaries);
            data.put("report",status.report());
            data.put("complete","READY".equals(status.state()));
            data.put("key",publishedKey);
            cache.write(CACHE,data);
        } catch (RuntimeException ignored) { /* The in-memory report is still available. Never write plaintext. */ }
    }

    void generate() {
        lastAttempt = clock.instant();
        try {
            var now = ZonedDateTime.now(clock);
            var day = now.toLocalDate();
            var material = mail.forReport();
            var forecast = forecast(now);
            var sources = sources(now, tasks.list(), material, forecast);
            var keyed = new LinkedHashMap<String,Source>();
            for (var source : sources) {
                // A task can reference a message but is still independently actionable.
                if (source.taskId() == null && choices.dismissedMail(source.mailId())) continue;
                keyed.put(hash(List.of(day,source)), source);
            }
            String key = hash(List.of(day,issueAt(now),material.digest().total(),material.digest().withBody(),keyed.keySet()));
            summaries.keySet().retainAll(keyed.keySet());
            if (key.equals(publishedKey) && status.report()!=null && summaries.size()==keyed.size()) {
                status = new Status("READY",keyed.size(),keyed.size(),status.report());
                return;
            }
            status = new Status("BUILDING",summaries.size(),keyed.size(),status.report());
            var batch = new LinkedHashMap<String,Source>();
            boolean reviewing = false;
            int budget = 0;
            failedItems = 0;
            for (var item : keyed.entrySet()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                var source = item.getValue();
                boolean ordinary = source.group().equals("REVIEW");
                if (ordinary && !reviewing) {
                    analyze(batch,day,keyed.size());
                    // Publish the AI-reviewed priority items first, then supplement them with other news.
                    if (!summaries.isEmpty()) publish(now,material,forecast,keyed,false);
                    reviewing = true;
                    budget = 0;
                }
                if (summaries.containsKey(item.getKey())) continue;
                int cost = estimate(source.facts());
                if (budget + cost > 1930 || batch.size() >= (ordinary ? 7 : 4)) {
                    analyze(batch,day,keyed.size());
                    budget = 0;
                }
                batch.put(item.getKey(),source);
                budget += cost;
            }
            analyze(batch,day,keyed.size());
            if (!issueAt(now).equals(issueAt(ZonedDateTime.now(clock)))) return;
            if (failedItems > 0) {
                if (!summaries.isEmpty()) publish(now,material,forecast,keyed,false);
                throw new IllegalStateException("Incomplete AI response");
            }
            publishedKey = key;
            publish(now,material,forecast,keyed,true);
            save(day);
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("Daily report incomplete ({}, {} unprocessed items)", error.getClass().getSimpleName(), failedItems);
            status = new Status("FAILED",summaries.size(),status.total(),status.report());
        } finally { busy.set(false); }
    }

    private void publish(ZonedDateTime now, DailyMailDigest.Material material, String forecast,
                         Map<String,Source> sources, boolean ready) {
        if (!issueAt(now).equals(issueAt(ZonedDateTime.now(clock)))) return;
        var lines = new ArrayList<Line>();
        sources.forEach((key,s) -> {
            var text = summaries.get(key);
            if (text != null && !"略".equals(text))
                lines.add(new Line(s.group(),s.title(),text,s.taskId(),s.mailId(),s.dueAt(),s.priority(),s.receivedAt(),s.reason(),null,null,false));
        });
        var report = new Report(now.toLocalDate(),clock.instant(),clock.getZone().getId(),
            material.digest().total(),material.digest().withBody(),forecast!=null,List.copyOf(lines),issueAt(now));
        status = new Status(ready ? "READY":"REVIEWING",summaries.size(),sources.size(),report);
    }

    private String hash(Object data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(data)));
    }

    private void analyze(Map<String,Source> batch, LocalDate day, int total) throws Exception {
        if (batch.isEmpty()) return;
        analyzeParts(batch,day,total,0);
        status = new Status(status.state(),summaries.size(),total,status.report());
        save(day);
        batch.clear();
    }

    // Leave room for the system prompt and JSON output even on 4k local models.
    static int estimate(Map<String,String> facts) {
        int cost = 12;
        for (String value : facts.values()) {
            int units = 0;
            for (int i=0; i<value.length(); i++) units += value.charAt(i)<128 ? 1:4;
            cost += 8 + units/3;
        }
        return cost;
    }

    private void analyzeParts(Map<String,Source> batch, LocalDate day, int total, int depth) throws Exception {
        if (batch.isEmpty()) return;
        var inputs = new LinkedHashMap<String,Map<String,String>>();
        var bindings = new LinkedHashMap<String,String>();
        batch.forEach((key,source) -> {
            String ref = "S" + (bindings.size()+1);
            inputs.put(ref,source.facts());
            bindings.put(ref,key);
        });
        JsonNode result;
        try {
            result = ai.dailyBrief(Map.of("today",day.toString(),"items",inputs));
        } catch (com.fasterxml.jackson.core.JsonProcessingException truncated) {
            result = mapper.createObjectNode();
        }
        for (var binding : bindings.entrySet()) {
            JsonNode value = result.path(binding.getKey());
            if (!value.isTextual()) continue;
            var text = value.asText().strip();
            boolean skip = "略".equals(text);
            if (skip && !batch.get(binding.getValue()).group().equals("REVIEW")) continue;
            if (!skip && (text.length()<4 || text.length()>600 || UNSAFE.matcher(text).find()
                    || text.codePoints().noneMatch(c -> Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN))) continue;
            summaries.put(binding.getValue(),text);
        }
        batch.keySet().removeIf(summaries::containsKey);
        if (batch.isEmpty()) return;
        if (batch.size()==1 && depth>0) {
            failedItems++;
            return;
        }
        var left = new LinkedHashMap<String,Source>();
        var right = new LinkedHashMap<String,Source>();
        for (var entry : batch.entrySet()) {
            (left.size() < (batch.size()+1)/2 ? left : right).put(entry.getKey(),entry.getValue());
        }
        analyzeParts(left,day,total,depth+1);
        analyzeParts(right,day,total,depth+1);
    }

    private String forecast(ZonedDateTime now) {
        try {
            var city = CITIES.getOrDefault(preferences.findById("weatherLocation").map(p -> p.getValue())
                .orElse("waterloo"),CITIES.get("waterloo"));
            var data = weather.weather(city.lat(),city.lon());
            var local = now.withZoneSameInstant(ZoneId.of(data.path("timezone").asText()));
            var current = data.path("current");
            var observed = LocalDateTime.parse(current.path("time").asText());
            if (!current.path("temperature_2m").isNumber() || !observed.toLocalDate().equals(local.toLocalDate())
                    || Math.abs(ChronoUnit.MINUTES.between(observed,local.toLocalDateTime()))>60) return null;
            String result = city.name()+" 当地 "+local.toLocalDate()+" "+local.getHour()+"时，"
                    + current.path("temperature_2m").asDouble()+"°C，天气代码(WMO) "+current.path("weather_code").asText();
            if (current.path("apparent_temperature").isNumber())
                result += "，体感 "+current.path("apparent_temperature").asDouble()+"°C";
            var hourly = data.path("hourly");
            int peak = -1;
            String when = "";
            int i=0;
            for (var time : hourly.path("time")) {
                var rain=hourly.path("precipitation_probability").path(i++);
                var at=LocalDateTime.parse(time.asText());
                if (at.toLocalDate().equals(local.toLocalDate()) && at.getHour()>=local.getHour()
                        && rain.isNumber() && rain.asInt()>peak) {
                    peak=rain.asInt(); when=at.toLocalTime().toString();
                }
            }
            return result+(peak<0 ? "" : "，剩余时段最高降水概率 "+peak+"%（"+when+"）");
        } catch (RuntimeException unavailable) { return null; }
    }


    private static void fit(Map<String,String> facts,String... fields) {
        for (var field : fields) {
            String value = facts.getOrDefault(field,"");
            while (value.length()>90 && estimate(facts)>1850) {
                int keep = value.length()/3;
                value = value.substring(0,keep) + " … " + value.substring(value.length()-keep);
                facts.put(field,value);
            }
        }
    }

    static List<Source> sources(ZonedDateTime now, List<TaskItem> tasks, DailyMailDigest.Material material, String forecast) {
        var result = new ArrayList<Source>();
        var linked = new HashSet<Long>();
        for (var task : tasks) if (task.getSourceMailId()!=null) linked.add(task.getSourceMailId());
        var today = now.toLocalDate();
        for (var task : tasks) {
            if (!"OPEN".equals(task.getStatus())) continue;
            var due = task.getDueAt()==null ? null : Instant.ofEpochMilli(task.getDueAt()).atZone(now.getZone());
            String group = due==null ? "UNDATED" : due.toLocalDate().isBefore(today) ? "OVERDUE" :
                due.toLocalDate().equals(today) ? "TODAY" : "UPCOMING";
            var facts = new TreeMap<String,String>();
            facts.put("kind","TASK");
            facts.put("group",group);
            facts.put("task",task.getText());
            facts.put("priority",task.getPriority());
            if (due!=null) facts.put("due",due.toLocalDateTime().truncatedTo(ChronoUnit.MINUTES).toString());
            if (task.getNotes()!=null) facts.put("notes",task.getNotes());
            Long mailId = task.getSourceMailId();
            if (mailId!=null) {
                String context = material.context().get(mailId);
                if (context!=null) facts.put("relatedMail",context);
            }
            fit(facts,"relatedMail","notes");
            result.add(new Source(group,task.getText(),task.getId(),mailId,task.getDueAt(),task.getPriority(),null,null,facts));
        }
        if (forecast!=null) result.add(new Source("WEATHER","今日天气",null,null,null,null,null,null,
            new TreeMap<>(Map.of("kind","WEATHER","forecast",forecast))));
        for (var entry : material.digest().entries()) {
            if (entry.score()<=0 || entry.read() || linked.contains(entry.id())) continue;
            String kind = entry.score()>=50 ? "MAIL":"REVIEW";
            var facts = new TreeMap<String,String>();
            facts.put("kind",kind);
            facts.put("subject",entry.subject());
            if (entry.receivedAt()!=null) facts.put("received",entry.receivedAt().toString());
            String body = material.context().getOrDefault(entry.id(),"");
            if (kind.equals("REVIEW")) body = body.substring(0,Math.min(body.length(),400));
            facts.put("body",body);
            if (entry.evidence()!=null && !body.contains(entry.evidence())) facts.put("excerpt",entry.evidence());
            if (entry.summary()!=null && (body.isBlank() || kind.equals("REVIEW"))) facts.put("summary",entry.summary());
            fit(facts,"body","excerpt","summary");
            result.add(new Source(kind,entry.subject(),null,entry.id(),null,null,entry.receivedAt(),entry.reason(),facts));
        }
        var order = List.of("TODAY","WEATHER","MAIL","OVERDUE","UPCOMING","UNDATED","REVIEW");
        result.sort(Comparator.comparingInt((Source s) -> order.indexOf(s.group()))
            .thenComparingInt(s -> "HIGH".equals(s.priority()) ? 0:1)
            .thenComparingLong(s -> s.dueAt()==null ? 0 : "OVERDUE".equals(s.group()) ? -s.dueAt():s.dueAt())
            .thenComparing(s -> Objects.toString(s.taskId(),"")));
        return result;
    }
}
