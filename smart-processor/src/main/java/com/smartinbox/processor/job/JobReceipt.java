package com.smartinbox.processor.job;

import com.smartinbox.processor.entity.JobApplication;
import com.smartinbox.processor.entity.MailSummary;
import com.smartinbox.processor.mail.MailTaskAnalyzer;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;
import static com.smartinbox.processor.job.JobApplicationMatcher.*;

/** AI proposes the fields. Only a verifiable receipt can create a row. */
record JobReceipt(String company, String role, String location, long appliedAt, String requisition) {
    private static final Pattern RECEIPT = Pattern.compile(
        "(?iu)\\b(?:thank(?:s| you)(?: again)? for (?:applying|(?:your )?application|completing your application)"
        + "|(?:received|submitted|completed) (?:your |the |an )?(?:[\\w-]+ ){0,3}application"
        + "|application (?:has been |was |is )?(?:successfully )?(?:received|submitted|confirmed|confirmation)"
        + "|successfully applied|thank you for taking the time to apply)\\b"
        + "|(?:已收到|收到您|收到你|感谢您?|感谢你).{0,30}(?:投递|申请|应聘|简历)|(?:投递|申请|简历).{0,12}(?:成功|已收到|已提交)");
    private static final Pattern EXCLUDE = Pattern.compile(
        "(?iu)not (?:be )?(?:moving|going|proceeding) (?:ahead|forward)|not to (?:move|proceed)|decided (?:to )?(?:pursue|move forward with) other|will not be (?:proceeding|moving|advancing)|"
        + "regret to|unfortunately|pursue other candidates|after (?:careful )?consideration|no longer under consideration|"
        + "not (?:been )?selected|withdrawn|rejected|interview invitation|invite you to (?:an? )?interview|"
        + "(?:complete|take) (?:the |your |an )?(?:coding |online )?(?:assessment|test)|offer letter|"
        + "未通过|很遗憾|不再推进|面试邀请|笔试邀请|测评邀请|撤回申请|录用通知");
    private static final Pattern NOT_RECEIPT = Pattern.compile(
        "(?iu)^(?:re|fw|fwd|回复|转发)\\s*[:：]|job alert|verification code|security code|"
        + "assessment|interview|rejection|application status|职位推荐|验证码|面试|笔试|拒信");
    private static final Pattern REQ = Pattern.compile(
        "(?iu)(?:\\b(?:req(?:uisition)?|job|posting|position)\\.?\\s*(?:id|number|no\\.?|#)|"
        + "\\breq\\b|职位编号|岗位编号)\\s*[:#：-]?\\s*((?=[a-z0-9-]*\\d)[a-z0-9-]{4,40})\\b");
    private static final Pattern SUBMITTED = Pattern.compile(
        "(?iu)(?:applied on|submitted on|application date|date applied|date submitted|submission date|投递时间|申请日期|投递日期|提交时间)"
        + "\\s*[:：]?\\s*(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}|\\d{4}年\\d{1,2}月\\d{1,2}日|[a-z]{3,9} \\d{1,2}, \\d{4})"
        + "(?:[T ](\\d{1,2}:\\d{2})(?::\\d{2})?\\s*(AM|PM|Z|[+-]\\d{2}:\\d{2})?)?");
    private static final Set<String> PLACEHOLDERS = Set.of("", "unknown", "n a", "null", "none", "未提供", "未知", "not specified", "not provided");
    private static final Set<String> GENERIC = Set.of("company","careers","jobs","recruiting","workday","greenhouse","lever","linkedin","indeed","icims","myworkday","招聘团队");

    private static String original(MailSummary m) {
        return (MailTaskAnalyzer.subject(m)+"\n"+MailTaskAnalyzer.body(m)).replaceAll("\\s+"," ").trim();
    }

    static boolean candidate(MailSummary m) {
        if (NOT_RECEIPT.matcher(MailTaskAnalyzer.subject(m)).find()) return false;
        String text = original(m);
        return RECEIPT.matcher(text).find() && !EXCLUDE.matcher(text).find();
    }

    private static boolean present(String original, String value) {
        String key = normalized(value);
        if (PLACEHOLDERS.contains(key) || value.contains("@") || value.contains("://")) return false;
        String text = normalized(original);
        return (" "+text+" ").contains(" "+key+" ") ||
            (key.matches(".*\\p{IsHan}.*") && text.contains(key));
    }

    static Optional<JobReceipt> verify(MailSummary m, JobMailAnalyzer.Analysis a) {
        if (!a.recruitment() || !"APPLIED".equals(a.stage()) || m.getCreatedTime()==null || !candidate(m))
            return Optional.empty();
        String text = original(m);
        if (!knownCompany(a.company()) || GENERIC.contains(normalized(a.company()))
            || !present(text+" "+Objects.toString(m.getSender(),""),a.company())
            || !present(text,a.role()) || Set.of("position","role","job","intern","internship","岗位","实习生").contains(normalized(a.role())))
            return Optional.empty();
        String location = present(text,a.location()) ? a.location() : "";
        return Optional.of(new JobReceipt(a.company(),a.role(),location,submission(text,m.getCreatedTime()),number(text)));
    }

    private static long submission(String text,LocalDateTime received) {
        ZoneId zone = ZoneId.systemDefault();
        var match = SUBMITTED.matcher(text);
        if (match.find()) {
            String day = match.group(1).replace('/','-').replace('年','-').replace('月','-').replace("日","");
            for (String pattern : List.of("uuuu-M-d","MMMM d, uuuu","MMM d, uuuu")) {
                try {
                    LocalDate date = LocalDate.parse(day, DateTimeFormatter.ofPattern(pattern,Locale.ENGLISH)
                        .withResolverStyle(ResolverStyle.STRICT));
                    String suffix = Objects.toString(match.group(3),"").toUpperCase(Locale.ROOT);
                    boolean ampm = Set.of("AM","PM").contains(suffix);
                    LocalTime time = match.group(2)==null ? LocalTime.NOON : LocalTime.parse(
                        match.group(2)+(ampm?suffix:""),DateTimeFormatter.ofPattern(ampm?"h:mma":"H:mm",Locale.ENGLISH));
                    var local = ZonedDateTime.of(date,time,ampm || suffix.isEmpty()?zone:ZoneOffset.of(suffix)).withZoneSameInstant(zone);
                    if (!local.toLocalDate().isAfter(received.toLocalDate()) && !local.toLocalDate().isBefore(received.toLocalDate().minusDays(90)))
                        return local.toInstant().toEpochMilli();
                } catch (DateTimeException ignored) { /* Try another explicit format. */ }
            }
        }
        return received.atZone(zone).toInstant().toEpochMilli();
    }

    static String number(String text) {
        var match = REQ.matcher(text);
        return match.find()?match.group(1).toLowerCase(Locale.ROOT):"";
    }

    private static String roleKey(String title) {
        return normalized(title).replaceAll("\\b(?:sde|swe|sw developer|software developer)\\b","software engineer")
            .replaceAll("\\b(internship)\\b","intern");
    }

    private static boolean containsWords(String a,String b) {
        return (" "+a+" ").contains(" "+b+" ") || (" "+b+" ").contains(" "+a+" ");
    }

    enum Match { REQUISITION, SAME, DIFFERENT, UNCERTAIN }

    Match compare(JobApplication existing, Set<String> previousNumbers) {
        if (!sameCompany(company,existing.getCompany())) return Match.DIFFERENT;
        if (!requisition.isBlank()) {
            if (previousNumbers.contains(requisition) ||
                Pattern.compile("(?i)(?<![a-z0-9])"+Pattern.quote(requisition)+"(?![a-z0-9])").matcher(existing.getJobUrl()).find())
                return Match.REQUISITION;
            if (!previousNumbers.isEmpty()) return Match.DIFFERENT;
        }
        String a = roleKey(role), b = roleKey(existing.getRole());
        String x = normalized(location), y = normalized(existing.getLocation());
        if (!x.isBlank() && !y.isBlank() && !containsWords(x,y)) {
            if (x.split(" ")[0].equals(y.split(" ")[0])) return Match.UNCERTAIN;
            return Match.DIFFERENT;
        }
        if (a.equals(b)) return Match.SAME;
        // Preserve specialty, seniority and term, but don't duplicate a title with a city suffix.
        if ((!x.isEmpty() && (a.equals(b+" "+x) || b.equals(a+" "+x)))
                || (!y.isEmpty() && (a.equals(b+" "+y) || b.equals(a+" "+y)))) return Match.SAME;
        // A shorter title may be a manually entered abbreviation of a longer role.
        var words = new HashSet<>(Arrays.asList(a.split(" ")));
        var prior = new HashSet<>(Arrays.asList(b.split(" ")));
        if (words.equals(prior)) return Match.SAME;
        if (words.containsAll(prior) || prior.containsAll(words)) return Match.UNCERTAIN;
        return Match.DIFFERENT;
    }
}
