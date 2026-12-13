package com.smartinbox.processor.mail;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

/** Local, read-only extraction. Never marks mail read, follows links or starts an AI job. */
@Service
public class DailyMailDigest {
    public record Digest(int total, int withBody, int ads, int deferred, List<Entry> entries) {}
    public record Entry(Long id, String subject, String source, String sender, LocalDateTime receivedAt,
                        boolean read, boolean starred, String reason, String summary, String evidence, int score) {}

    private final EntityManager em;
    private final MailTaskPlanService plans;

    public DailyMailDigest(EntityManager em, MailTaskPlanService plans) {
        this.em = em;
        this.plans = plans;
    }

    // Scalar projection keeps the persistence context from retaining all of the body CLOBs.
    public record Row(Long id, String subject, String source, String sender, LocalDateTime receivedAt,
                      Boolean read, Boolean starred, Long snoozedUntil, String category, String action,
                      String status, Integer urgency, String summary, String text, String html) {}

    @Transactional(readOnly = true)
    public Digest scan() {
        return scan(null);
    }

    public record Material(Digest digest, Map<Long,String> context) {}

    @Transactional(readOnly = true)
    public Material forReport() {
        var context = new HashMap<Long,String>();
        return new Material(scan(context), context);
    }

    private Digest scan(Map<Long,String> context) {
        long now = System.currentTimeMillis();
        var required = new HashMap<Long, MailTaskAnalyzer.Suggestion>();
        for (var task : plans.overview().tasks()) {
            var suggestion = task.suggestion();
            if ("REQUIRED".equals(suggestion.obligation())) required.putIfAbsent(task.mailId(), suggestion);
        }
        var query = em.createQuery("""
                select new com.smartinbox.processor.mail.DailyMailDigest$Row(
                    m.id, coalesce(nullif(trim(m.originalSubject), ''), m.subject), m.source, m.sender,
                    m.createdTime, m.inboxRead, m.starred, m.snoozedUntil, m.category, m.action, m.status, m.urgency,
                    m.summary, m.content, m.htmlContent)
                from MailSummary m
                where m.source in :sources and (m.createdTime >= :cutoff
                    or ((m.inboxRead = false or m.inboxRead is null) and m.snoozedUntil <= :now))
                """, Row.class)
                .setParameter("sources", MailWindow.SOURCES).setParameter("cutoff", MailWindow.cutoff())
                .setParameter("now", now).setHint("org.hibernate.fetchSize", 16);
        List<Entry> entries = new ArrayList<>();
        int withBody = 0, ads = 0, deferred = 0;
        try (var rows = query.getResultStream()) {
            var iterator = rows.iterator();
            while (iterator.hasNext()) {
                Row row = iterator.next();
                String body = body(row);
                if (!body.isBlank()) withBody++;
                Entry entry = extract(row, body, required.get(row.id()), now);
                if (context != null && !entry.read() && entry.score() > 0) {
                    String text = body.replaceAll("[<>]+", " ").replaceAll("\\s+", " ").trim();
                    if (CODE.matcher(text).find() || CODE.matcher(entry.subject()).find())
                        text = DIGITS.matcher(text).replaceAll("••••");
                    // Preserve the lead, central evidence and closing instructions on long messages.
                    if (text.length() > 2400) text = clip(text, 1700) + " … " + text.substring(text.length()-680);
                    context.put(entry.id(), text);
                }
                if ("AD".equals(entry.reason())) ads++;
                if ("SNOOZED".equals(entry.reason())) deferred++;
                entries.add(entry);
            }
        }
        entries.sort(Comparator.comparingInt(Entry::score).reversed()
                .thenComparing(Entry::receivedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::id, Comparator.reverseOrder()));
        return new Digest(entries.size(), withBody, ads, deferred, List.copyOf(entries));
    }

    private record Signal(String reason, int weight, Pattern pattern) {
        Signal(String reason, int weight, String regex) {
            this(reason, weight, Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL));
        }
    }
    private static final List<Signal> SIGNALS = List.of(
            new Signal("SECURITY", 85, "\\b(?:security alert|suspicious activity|unusual (?:activity|sign.in)|new (?:login|sign.in)|unauthorized access|account (?:locked|suspended|compromised)|password (?:was )?changed)\\b|异常登录|异地登录|安全警报|账号被盗|账户冻结|密码已更改"),
            new Signal("DEADLINE", 82, "\\b(?:deadlines?|due (?:by|on|at|date|today|tomorrow|this|next|before|[0-9]{1,4}|monday|tuesday|wednesday|thursday|friday|saturday|sunday)|no later than|last day to|expires? (?:on|at|today|tomorrow)|(?:submit|respond|reply|complete|confirm|register|return|apply|pay)\\b.{0,70}?\\b(?:by|before))\\b|截止|截至|最后期限|到期|逾期|前(?:提交|确认|回复|完成|缴费)"),
            new Signal("CHANGE", 78, "\\b(?:cancelled|canceled|rescheduled|postponed|moved to|(?:schedule|room|venue|location|time) (?:has )?changed|class cancellation)\\b|已取消|改期|推迟|延期|时间变更|地点变更|停课|改至"),
            new Signal("INTERVIEW", 73, "\\b(?:interview (?:invitation|scheduled|confirmation|request|with|for|on|at)|invite you to (?:an |a )?interview|coding assessment|online assessment|final exam|midterm|exam (?:schedule|date|room))\\b|面试|笔试|考试安排|期中考|期末考"),
            new Signal("ACTION", 68, "(?<!no )\\b(?:action (?:is )?required|response required|you (?:must|need to|are required to)|please (?:reply|respond|submit|confirm|complete|sign|send|review|provide|upload|return|pay|choose|schedule|verify))\\b|请(?:于|在|尽快|务必|回复|确认|提交|填写|完成|上传|签署|缴费)|务必|需要你")
    );
    private static final Pattern NEWSLETTER = Pattern.compile("(?i)\\b(?:newsletters?|(?:weekly|monthly) (?:digest|roundup|update)|highlights|e-news)\\b|周报|月报|资讯汇总");
    private static final Pattern AD = Pattern.compile("(?i)\\[?(ad|广告|spam|promotion)\\]?");
    private static final Pattern NOISE = Pattern.compile("(?i)^(?:view (?:this |the )?(?:email|message|newsletter|in browser)|unsubscribe|manage (?:email )?preferences|退订|在浏览器中|dear |hello\\b|hi\\b|您好|你好)");
    private static final Pattern LINK = Pattern.compile("(?i)(?:https?://|www\\.|mailto:|cid:|data:image/)[^\\s<>，。]+");
    private static final Pattern CODE = Pattern.compile("(?i)\\b(?:verification code|security code|one.time (?:code|password|passcode)|otp|passcode)\\b|验证码|动态口令");
    private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{4,8}(?![0-9])");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\u200B-\\u200F\\uFEFF]+");
    private static final Pattern HTML_TAG = Pattern.compile("(?i)<(?:!doctype|html|head|body|p|div|table|span|a|br|style|script|b|strong|h[1-6]|ul|li)\\b");

    private static Entry extract(Row row, String body, MailTaskAnalyzer.Suggestion planned, long now) {
        boolean read = Boolean.TRUE.equals(row.read()), starred = Boolean.TRUE.equals(row.starred());
        String subject = clean(row.subject()), summary = clean(row.summary());
        if (summary.startsWith("[AI Offline]")) summary = "";
        String reason = "UPDATE";
        String flat = body.replace('\n', ' ');
        int weight = 15, at = -1;
        // Search all of both versions before limiting the excerpt. A deadline can be the last line.
        for (Signal signal : SIGNALS) {
            var hit = signal.pattern().matcher(flat);
            boolean found = hit.find();
            if (found && at == -1) at = hit.start();
            if (weight < signal.weight() && (found || signal.pattern().matcher(subject).find())) {
                reason = signal.reason();
                weight = signal.weight();
            }
            if (found) break;
        }
        boolean confirmed = false;
        if (!read && planned != null) {
            String quote = clean(planned.evidence());
            int match = quote.length() < 4 ? -1 : flat.indexOf(quote);
            // The cached plan may lag behind an enriched message. Verify its quote before use.
            confirmed = match >= 0;
            if (confirmed && weight < 68) {
                at = match;
                reason = "ACTION";
                weight = 68;
            }
        }
        // A campus newsletter may mention many deadlines without assigning the reader a task.
        if (!confirmed && NEWSLETTER.matcher(subject).find() && !"SECURITY".equals(reason)) {
            reason = "UPDATE";
            weight = 15;
        }
        if (starred && weight < 60) {
            reason = "STARRED";
            weight = 60;
        }
        if (!read && row.snoozedUntil() != null && row.snoozedUntil() <= now) {
            reason = "REMINDER";
            weight = Math.max(75, weight);
        }
        int score = weight + Math.min(6, Math.max(0, Objects.requireNonNullElse(row.urgency(), 0)))
                + (starred ? 8 : 0) - (read ? 16 : 0);
        score = Math.max(1, score);
        if (AD.matcher(Objects.toString(row.category(), "").trim()).matches()
                || "IGNORE".equalsIgnoreCase(row.action()) || "IGNORED".equalsIgnoreCase(row.status())) {
            reason = "AD";
            score = 0;
        } else if (row.snoozedUntil() != null && row.snoozedUntil() > now) {
            reason = "SNOOZED";
            score = 0;
        }
        String excerpt = excerpt(body, at);
        if (CODE.matcher(subject).find() || CODE.matcher(body).find() || CODE.matcher(summary).find()) {
            subject = DIGITS.matcher(subject).replaceAll("••••");
            summary = DIGITS.matcher(summary).replaceAll("••••");
            excerpt = DIGITS.matcher(excerpt).replaceAll("••••");
        }
        return new Entry(row.id(), clip(subject, 180), row.source(), clip(clean(row.sender()), 120),
                row.receivedAt(), read, starred, reason, clip(summary, 180), excerpt, score);
    }

    private static String excerpt(String body, int at) {
        if (at < 0) {
            // Skip boilerplate only for the generic preview, never for the priority scan.
            int pos = 0;
            while (pos < body.length() && NOISE.matcher(body).region(pos, body.length()).lookingAt()) {
                int end = body.indexOf('\n', pos);
                if (end < 0) break;
                pos = end + 1;
            }
            at = pos;
        }
        int start = Math.max(0, at - 75);
        for (int i = at - 1; i >= start; i--) {
            if ("\n。！？".indexOf(body.charAt(i)) >= 0 || (body.charAt(i) == '.' && body.charAt(i + 1) == ' ')) {
                start = i + 1;
                break;
            }
        }
        if (start < body.length() && Character.isLowSurrogate(body.charAt(start))) start++;
        return clip(body.substring(start, Math.min(body.length(), start + 222)).replace('\n', ' ').stripLeading(), 220);
    }

    private static String clip(String value, int max) {
        if (value.length() <= max) return value;
        int end = max - 1;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end).stripTrailing() + "…";
    }

    private static String clean(String text) {
        if (text == null) return "";
        return SPACES.matcher(LINK.matcher(text).replaceAll(" ")).replaceAll(" ").trim();
    }

    private static String body(Row row) {
        String raw = Objects.toString(row.text(), "");
        String rich = Objects.toString(row.html(), "");
        String text = raw.equals(rich) || HTML_TAG.matcher(raw).find() ? htmlText(raw) : HtmlUtils.htmlUnescape(raw);
        String plain = lines(text);
        if (rich.isBlank() || raw.equals(rich)) return plain;
        String html = lines(htmlText(rich));
        String flat = plain.replace('\n', ' '), alternative = html.replace('\n', ' ');
        if (flat.startsWith(alternative)) return plain;
        if (alternative.startsWith(flat)) return html;
        return plain + "\n" + html;
    }

    private static String lines(String text) {
        return text.lines().map(DailyMailDigest::clean).filter(s -> !s.isBlank())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    /** Parse only text nodes, never render HTML or request linked images. */
    private static String htmlText(String html) {
        if (html.isBlank()) return "";
        StringBuilder out = new StringBuilder();
        try {
            new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
                private int hidden;
                @Override public void handleStartTag(HTML.Tag tag, MutableAttributeSet attrs, int pos) {
                    if (hidden > 0 || tag == HTML.Tag.HEAD || tag == HTML.Tag.SCRIPT || tag == HTML.Tag.STYLE
                            || attrs.isDefined("hidden") || Objects.toString(attrs.getAttribute(HTML.Attribute.STYLE), "")
                            .replace(" ", "").toLowerCase(Locale.ROOT).contains("display:none")) hidden++;
                }
                @Override public void handleEndTag(HTML.Tag tag, int pos) {
                    if (hidden > 0) hidden--;
                    else if (tag.isBlock() || tag == HTML.Tag.TD) out.append('\n');
                }
                @Override public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attrs, int pos) {
                    if (tag == HTML.Tag.BR && hidden == 0) out.append('\n');
                }
                @Override public void handleText(char[] chars, int pos) {
                    if (hidden == 0) out.append(chars);
                }
            }, true);
        } catch (IOException ignored) {
            // StringReader is local. Retain any text already extracted from malformed mail.
        }
        return out.toString();
    }
}
