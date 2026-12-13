package com.smartinbox.processor.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.cache.SourceSnapshotStore;
import com.smartinbox.processor.service.AiService;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@RestController
@RequestMapping("/api/dashboard/news-brief")
public class DailyNewsController {
    public record Item(String title, String url, String source, Instant published, String summary, boolean ai) {}
    public record Edition(Instant generated, List<Item> items) {}
    public record Report(Edition zh, Edition en, boolean updating, boolean failedZh, boolean failedEn) {}
    private final NewsEditionSource source;
    private final AiService ai;
    private final SourceSnapshotStore store;
    private final Clock clock;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r,"daily-news"); t.setDaemon(true); return t;
    });
    private volatile Report report;
    private Instant lastAttempt;

    @org.springframework.beans.factory.annotation.Autowired
    public DailyNewsController(NewsEditionSource source, AiService ai, ObjectMapper json) {
        this(source,ai,new SourceSnapshotStore(json),Clock.systemDefaultZone());
    }
    DailyNewsController(NewsEditionSource source, AiService ai, SourceSnapshotStore store, Clock clock) {
        this.source=source; this.ai=ai; this.store=store; this.clock=clock;
        report=new Report(restore(true),restore(false),false,false,false);
    }
    private static String key(boolean zh) { return zh ? "news-edition-v2-zh" : "news-edition-v2-en"; }
    private Edition restore(boolean zh) {
        return store.load(key(zh),Item.class).map(s -> new Edition(s.savedAt(),s.items())).orElse(null);
    }
    @EventListener(ApplicationReadyEvent.class)
    public void start() { worker.scheduleWithFixedDelay(() -> schedule(false),5,60,TimeUnit.SECONDS); }
    @PreDestroy void close() { worker.shutdownNow(); }

    @GetMapping public Report current() { return report; }
    @PostMapping public Report refresh() { return schedule(true); }

    static LocalDate issue(ZonedDateTime date) {
        return date.toLocalDate().minusDays(date.getHour()<9 ? 1 : 0);
    }
    private boolean due(Edition edition) {
        return edition==null || issue(edition.generated.atZone(clock.getZone())).isBefore(issue(ZonedDateTime.now(clock)));
    }

    synchronized Report schedule(boolean manual) {
        var old=report;
        var now=clock.instant();
        if (old.updating || (lastAttempt!=null && lastAttempt.plusSeconds(manual?60:900).isAfter(now)
                && issue(lastAttempt.atZone(clock.getZone())).equals(issue(ZonedDateTime.now(clock))))) return old;
        boolean zh=manual || due(old.zh) || old.failedZh;
        boolean en=manual || due(old.en) || old.failedEn;
        if (!zh && !en) return old;
        lastAttempt=now;
        var pending=new Report(old.zh,old.en,true,false,false);
        report=pending;
        worker.execute(() -> {
            var chinese=zh ? generate(true) : old.zh;
            var english=en && !Thread.currentThread().isInterrupted() ? generate(false) : old.en;
            report=new Report(chinese==null ? old.zh : chinese, english==null ? old.en : english,
                false,chinese==null,english==null);
        });
        return pending;
    }

    Edition generate(boolean zh) {
        try {
            var stories=source.collect(zh,clock.instant());
            if (stories.isEmpty()) return null;
            var prompt=new LinkedHashMap<String,Object>();
            for (int i=0;i<stories.size();i++) {
                var s=stories.get(i);
                prompt.put("s"+i,Map.of("title",s.article().title(),"sentences",s.sentences()));
            }
            JsonNode picks=null;
            try { picks=ai.newsHighlights(prompt); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return null; }
            catch (Exception unavailable) { /* Fall back to source sentences, clearly labelled. */ }
            List<Item> articles=new ArrayList<>();
            for (int i=0;i<stories.size();i++) {
                var story=stories.get(i);
                articles.add(summarize(story,zh,picks==null ? null : picks.path("s"+i)));
            }
            var edition=new Edition(clock.instant(),List.copyOf(articles));
            store.save(key(zh),edition.items,edition.generated);
            return edition;
        } catch (RuntimeException failure) { return null; }
    }

    static Item summarize(NewsEditionSource.Story story, boolean zh, JsonNode picks) {
        var sentences=story.sentences();
        var selected=new TreeSet<Integer>();
        if (picks!=null && picks.isArray()) {
            for (var index:picks) {
                if (index.isInt() && index.intValue()>=0 && index.intValue()<sentences.size())
                    selected.add(index.intValue());
                if (selected.size()==2) break;
            }
        }
        boolean model=selected.size()>=2;
        if (!model) {
            selected.clear();
            for (int i=0;i<Math.min(sentences.size(),2);i++) selected.add(i);
        }
        String text=String.join(zh?"":" ",selected.stream().map(sentences::get).toList());
        var c=story.article();
        return new Item(c.title(),c.url(),c.source(),c.published(),text,model);
    }
}
