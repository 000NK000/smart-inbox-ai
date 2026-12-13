package com.smartinbox.processor.news;

import com.smartinbox.processor.controller.DashboardController;
import com.smartinbox.processor.controller.DashboardController.NewsItem;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import jakarta.annotation.PreDestroy;

@Component
class NewsEditionSource {
    record Feed(String name, String url, String host) {}
    record Candidate(String title, String url, String source, Instant published, String excerpt) {}
    record Story(Candidate article, List<String> sentences) {}
    static final List<Feed> ZH = List.of(
        new Feed("中国新闻网","https://www.chinanews.com.cn/rss/importnews.xml","www.chinanews.com.cn"),
        new Feed("法国国际广播电台","https://www.rfi.fr/cn/rss","www.rfi.fr"),
        new Feed("联合国新闻","https://news.un.org/feed/subscribe/zh/news/all/rss.xml","news.un.org"),
        new Feed("中国新闻网","https://www.chinanews.com.cn/rss/scroll-news.xml","www.chinanews.com.cn"));
    static final List<Feed> EN = List.of(
        new Feed("NBC News","https://feeds.nbcnews.com/nbcnews/public/world","www.nbcnews.com"),
        new Feed("CBS News","https://www.cbsnews.com/latest/rss/world","www.cbsnews.com"),
        new Feed("ABC News","https://abcnews.go.com/abcnews/internationalheadlines","abcnews.go.com"),
        new Feed("BBC News","https://feeds.bbci.co.uk/news/world/rss.xml","www.bbc.co.uk"));
    private static final Pattern PARAGRAPH = Pattern.compile("(?is)<p(?:\\s[^>]*)?>(.*?)</p>");
    private static final Pattern SKIP = Pattern.compile("(?i)web browser|cookies|sign up|subscribe|newsletter|click here|all rights reserved|copyright|no new alerts|watch live|阅读原文|扫码|客户端|责任编辑|【编辑|广告|视频加载|https?://");
    private final DashboardController rss;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(5, r -> {
        var t = new Thread(r, "news-source"); t.setDaemon(true); return t;
    });
    NewsEditionSource(DashboardController rss) { this.rss = rss; }
    @PreDestroy void close() { pool.shutdownNow(); }

    byte[] fetch(String url) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(7))
            .header("User-Agent","Mozilla/5.0").GET().build();
        var response = client.send(request,HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode()!=200 || response.body().length > 5_000_000) throw new IOException();
        return response.body();
    }

    static boolean permitted(String url, Feed feed) {
        try {
            var uri = URI.create(url);
            return "https".equals(uri.getScheme()) && feed.host.equalsIgnoreCase(uri.getHost())
                && uri.getUserInfo()==null && uri.getPort()==-1 && uri.getPath().length()>1;
        } catch (RuntimeException invalid) { return false; }
    }

    static boolean language(String text, boolean zh) {
        long han = text.codePoints().filter(c -> Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN).count();
        return zh ? han>=4 && han*5>=text.length() : han==0 && text.matches(".*[a-zA-Z]{3}.*");
    }

    static Optional<Candidate> candidate(NewsItem item, Feed feed, boolean zh, Instant now) {
        if (!permitted(item.url(),feed)) return Optional.empty();
        try {
            var date = ZonedDateTime.parse(item.publishedAt().trim(),DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            String title = NewsBriefService.plain(item.title());
            if (title.matches(".*(桌面版上线|新品发布|品牌推广|优惠促销|广告|有奖征集).*")) return Optional.empty();
            if (date.isAfter(now.plusSeconds(300)) || date.isBefore(now.minus(Duration.ofHours(24)))
                    || !language(title,zh) || title.length()>260) return Optional.empty();
            return Optional.of(new Candidate(title,item.url(),feed.name,date,NewsBriefService.plain(item.summary())));
        } catch (RuntimeException ex) { return Optional.empty(); }
    }

    private List<Candidate> latest(Feed feed, boolean zh, Instant now) {
        try {
            return rss.parseRss(fetch(feed.url),"digest").stream()
                .flatMap(i -> candidate(i,feed,zh,now).stream()).limit(12).toList();
        } catch (Exception failure) { return List.of(); }
    }

    private static String normalize(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]",""); }
    static boolean similar(String first, String second, boolean zh) {
        String a=normalize(first), b=normalize(second);
        if (a.isBlank() || b.isBlank() || a.contains(b) || b.contains(a)) return true;
        Set<String> x=tokens(first,zh), y=tokens(second,zh);
        int size=Math.min(x.size(),y.size());
        x.retainAll(y);
        return size>=3 && x.size()>=size*(zh ? .55 : .5);
    }
    private static Set<String> tokens(String s, boolean zh) {
        var out = new HashSet<String>();
        if (zh) {
            String text = normalize(s);
            for (int i=1;i<text.length();i++) out.add(text.substring(i-1,i+1));
        } else {
            for (String token:s.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                if (token.length()>3 && !Set.of("with","after","from","over","have","says","what","about","that","more","than","into").contains(token))
                    out.add(token.replaceFirst("ian$","ia").replaceFirst("s$",""));
        }
        return out;
    }

    // Restrict extraction to the publisher's article, excluding recommendations, captions and navigation.
    static String articleBody(String html, boolean zh) {
        int start=html.indexOf(zh ? "<!--正文start-->" : "<article");
        if (start<0) return "";
        if (zh) start+="<!--正文start-->".length();
        int end=html.indexOf(zh ? "<!--正文end-->" : "</article>",start);
        if (end<0) return "";
        return html.substring(start,end).replaceAll("(?is)<(aside|nav|footer|figure|table)\\b[^>]*>.*?</\\1>"," ");
    }

    static List<String> sentences(Candidate c, String html, boolean zh) {
        List<String> parts = new ArrayList<>();
        parts.add(c.excerpt);
        var paragraphs = PARAGRAPH.matcher(html.replaceAll("(?is)<(script|style|noscript)\\b[^>]*>.*?</\\1>"," "));
        while (parts.size()<12 && paragraphs.find()) {
            String text = NewsBriefService.plain(paragraphs.group(1)).strip();
            if (text.length() >= (zh ? 24 : 55) && !SKIP.matcher(text).find()) parts.add(text);
        }
        List<String> result = new ArrayList<>();
        for (String paragraph:parts) {
            String cleaned=paragraph.replaceAll("[\\s\u00a0\u3000]+"," ").strip();
            for (String sentence:cleaned.split(zh ? "(?<=[。！？])" : "(?<=[.!?])\\s+(?=[A-Z“])")) {
                String s=sentence.strip().replaceAll(" +([,.;!?])","$1");
                if (!zh && (!s.matches(".*[.!?][\"”’]?$") || s.chars().filter(ch -> ch=='"').count()%2!=0
                        || s.contains("“")!=s.contains("”") || s.matches("(?i).*(?:Mr|Mrs|Dr|Ms|St|U\\.S|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\.$"))) continue;
                if (zh && !s.matches(".*[。！？][”’]?$")) continue;
                if (s.length()<(zh ? 20 : 50) || s.length()>(zh ? 118 : 300) || !language(s,zh)
                    || SKIP.matcher(s).find() || s.endsWith("...") || s.endsWith("…")
                    || similar(c.title,s,zh) || result.stream().anyMatch(x -> similar(x,s,zh))) continue;
                result.add(s);
                if (result.size()==8) return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }

    Story read(Candidate c, boolean zh) {
        String html="";
        try {
            if (!zh || c.url.startsWith("https://www.chinanews.com.cn/"))
                html=articleBody(new String(fetch(c.url),StandardCharsets.UTF_8),zh);
        }
        catch (Exception ignored) { /* Use the publisher's RSS summary if sufficiently detailed. */ }
        return new Story(c,sentences(c,html,zh));
    }

    List<Story> collect(boolean zh, Instant now) {
        var feeds = (zh ? ZH : EN).stream().map(f -> CompletableFuture.supplyAsync(() -> latest(f,zh,now),pool)).toList();
        List<Candidate> chosen=new ArrayList<>();
        for (int rank=0;rank<12 && chosen.size()<10;rank++) {
            for (var batch:feeds) {
                var items=batch.join();
                if (items.size()<=rank || chosen.size()>=10) continue;
                var c=items.get(rank);
                if (chosen.stream().noneMatch(x -> x.url.equals(c.url) || similar(x.title,c.title,zh)
                    || (!zh && similar(x.title+" "+x.excerpt, c.title+" "+c.excerpt,false)))) chosen.add(c);
            }
        }
        var tasks = chosen.stream().map(c -> CompletableFuture.supplyAsync(() -> read(c,zh),pool)).toList();
        List<Story> selected=new ArrayList<>();
        for (var task:tasks) {
            var story=task.join();
            if (story.sentences.isEmpty() || story.sentences.size()==1 && story.sentences.get(0).length()<(zh?65:160)) continue;
            if (!zh && selected.stream().anyMatch(old -> sameEvent(old,story))) continue;
            selected.add(story);
            if (selected.size()==6) break;
        }
        return selected;
    }

    private static boolean sameEvent(Story a, Story b) {
        var left=tokens(a.article.title+" "+a.article.excerpt+" "+a.sentences.get(0),false);
        var right=tokens(b.article.title+" "+b.article.excerpt+" "+b.sentences.get(0),false);
        int size=Math.min(left.size(),right.size());
        left.retainAll(right);
        return left.size()>=4 && left.size()>=.28*size;
    }
}
