package com.smartinbox.processor.news;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.cache.SourceSnapshotStore;
import com.smartinbox.processor.controller.DashboardController.NewsItem;
import com.smartinbox.processor.service.AiService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyNewsTest {
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private final Instant now=Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    private final NewsEditionSource.Candidate event=new NewsEditionSource.Candidate("渡轮新航线开始运营",
        "https://www.chinanews.com.cn/test","中国新闻网",now,"渡轮新航线开始运营");
    private final List<String> details=List.of("首班渡轮将于明天早上七点从北岸码头出发。","乘客可通过线上渠道购买当月船票，儿童半价。","每艘轮船均配备自行车架，骑行者可随船携带自行车。");

    @Test void rejectsHeadlinesAndWrongLanguage() {
        assertEquals("",NewsEditionSource.articleBody("<!--正文start--><!--正文end--><p>推荐阅读</p>",true));
        assertEquals("<article><p>First</p>",NewsEditionSource.articleBody("<article><p>First</p></article><p>Recommended</p>",false));
        assertTrue(NewsEditionSource.sentences(event,"<p>渡轮新航线开始运营</p><script><p>"+details.get(0)+"</p></script>",true).isEmpty());
        assertTrue(NewsEditionSource.sentences(event,"<p>"+String.join("",details)+"</p>",false).isEmpty());
        assertEquals(details,NewsEditionSource.sentences(event,"<p>"+String.join("",details)+"</p>",true));
        assertFalse(NewsEditionSource.language("Annual rainfall exceeds record levels",true));
        assertFalse(NewsEditionSource.language("城市计划启动新线路",false));
        assertTrue(NewsEditionSource.similar("New ferry launched in northern district", "Northern district launches new ferry",false));
    }

    @Test void enforcesPublisherAndPublicationWindow() {
        var feed=NewsEditionSource.ZH.get(0);
        assertFalse(NewsEditionSource.permitted("https://www.chinanews.com.cn.example.org/news",feed));
        assertFalse(NewsEditionSource.permitted("https://user@www.chinanews.com.cn/page",feed));
        var item=new NewsItem(event.title(),event.url(),"", "Sat, 12 Dec 2026 18:01:00 +0800",event.excerpt());
        assertTrue(NewsEditionSource.candidate(item,feed,true,Instant.parse("2026-12-12T12:00:00Z")).isPresent());
        assertTrue(NewsEditionSource.candidate(item,feed,true,Instant.parse("2026-12-13T12:00:00Z")).isEmpty());
    }

    @Test void onlyVerbatimValidSelectionsSurvive() throws Exception {
        var story=new NewsEditionSource.Story(event,details);
        var item=DailyNewsController.summarize(story,true,json.readTree("[2,0,0,77]"));
        assertTrue(item.ai());
        assertEquals(details.get(0)+details.get(2),item.summary());
        var fallback=DailyNewsController.summarize(story,true,json.readTree("[\"invented\",-1]"));
        assertFalse(fallback.ai());
        assertEquals(details.get(0)+details.get(1),fallback.summary());
    }

    @Test void cacheAndDailyCutover(@TempDir Path dir) throws Exception {
        var store=new SourceSnapshotStore(json,dir);
        var source=mock(NewsEditionSource.class);
        var ai=mock(AiService.class);
        var clock=Clock.fixed(now,ZoneOffset.UTC);
        when(source.collect(true,now)).thenReturn(List.of(new NewsEditionSource.Story(event,details)));
        when(ai.newsHighlights(any())).thenThrow(new IllegalStateException());
        var first=new DailyNewsController(source,ai,store,clock);
        var edition=first.generate(true);
        assertFalse(edition.items().get(0).ai());
        when(source.collect(true,now)).thenReturn(List.of());
        assertNull(first.generate(true));
        first.close();
        var next=new DailyNewsController(source,ai,store,clock);
        assertEquals(edition,next.current().zh());
        assertNull(next.current().en());
        next.close();
        var nine=ZonedDateTime.parse("2026-12-13T09:00:00-05:00[America/New_York]");
        assertEquals(nine.toLocalDate(),DailyNewsController.issue(nine));
        assertEquals(nine.toLocalDate().minusDays(1),DailyNewsController.issue(nine.minusSeconds(1)));
    }
}
