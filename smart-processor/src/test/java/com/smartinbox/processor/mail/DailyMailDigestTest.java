package com.smartinbox.processor.mail;

import com.smartinbox.processor.entity.MailSummary;
import com.smartinbox.processor.repository.MailSummaryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@DataJpaTest(properties = {"spring.cloud.bootstrap.enabled=false", "spring.cloud.nacos.discovery.enabled=false",
        "spring.cloud.nacos.config.enabled=false"}, showSql = false)
@ContextConfiguration(classes = DailyMailDigestTest.Config.class)
class DailyMailDigestTest {
    @Configuration
    @EntityScan(basePackageClasses = MailSummary.class)
    @EnableJpaRepositories(basePackageClasses = MailSummaryRepository.class)
    @Import(DailyMailDigest.class)
    static class Config {}

    @Autowired DailyMailDigest digest;
    @Autowired MailSummaryRepository mails;
    @MockBean MailTaskPlanService plans;

    @BeforeEach void noPlans() {
        existingPlans(List.of());
    }

    private void existingPlans(List<MailTaskPlanService.Task> tasks) {
        when(plans.overview()).thenReturn(new MailTaskPlanService.Overview("COMPLETE", 120,
                0, 0, 0, List.of(), tasks, null, null, "", 1));
    }

    private MailSummary mail(String source, String subject, int hoursAgo) {
        MailSummary message = new MailSummary();
        message.setSubject(subject);
        message.setSource(source);
        message.setCreatedTime(LocalDateTime.now().minusHours(hoursAgo));
        return mails.save(message);
    }

    @Test void includesReadAcrossMailboxesAndOnlyDueUnreadOlderReminders() {
        var read = mail("Google Mail", "Original", 119);
        read.setInboxRead(true);
        read.setContent("Normal update");
        mail("QQMAIL", "Other", 1);
        mail("GMAIL", "Old", 121);
        mail("NEWS", "Not email", 1);
        long now = System.currentTimeMillis();
        mail("Outlook", "Later", 121).setSnoozedUntil(now + 3600000);
        var reminder = mail("Microsoft 365", "Due", 240);
        reminder.setSnoozedUntil(now - 1000);
        var oldRead = mail("QQ Mail", "Completed", 240);
        oldRead.setSnoozedUntil(now - 1000);
        oldRead.setInboxRead(true);
        mails.flush();

        var result = digest.scan();
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.withBody()).isOne();
        assertThat(result.entries()).extracting(DailyMailDigest.Entry::subject)
                .containsExactly("Due", "Other", "Original");
        assertThat(result.entries().get(0).reason()).isEqualTo("REMINDER");
        assertThat(result.entries().get(2).read()).isTrue();
        assertThat(reminder.isInboxRead()).isFalse();
    }

    @Test void ranksActionAndLateDeadlineOverGenericSchoolNewsAndRetainsSuppressedEntries() {
        var news = mail("OUTLOOK", "Newsletter", 1);
        news.setUrgency(6);
        news.setContent("No action required. College calendar and deadlines for summer camp.");
        var late = mail("GMAIL", "AI title", 12);
        late.setOriginalSubject("Original title");
        late.setContent("x".repeat(40000) + " Please submit your assignment by Monday at 14:00.");
        var action = mail("GMAIL", "Instructions", 10);
        action.setContent("请确认新地址。");
        var ad = mail("GMAIL", "Ad", 1);
        ad.setCategory("[广告]");
        ad.setContent("Action required");
        ad.setStarred(true);
        var later = mail("QQ Mail", "Snoozed", 2);
        later.setContent("Account locked");
        later.setSnoozedUntil(System.currentTimeMillis() + 3600000);
        mails.flush();

        var result = digest.scan();
        assertThat(result.ads()).isOne();
        assertThat(result.deferred()).isOne();
        assertThat(result.entries()).extracting(DailyMailDigest.Entry::reason)
                .containsExactly("DEADLINE", "ACTION", "UPDATE", "AD", "SNOOZED");
        var first = result.entries().get(0);
        assertThat(first.subject()).isEqualTo("Original title");
        assertThat(first.evidence()).contains("Monday at 14:00").hasSizeLessThanOrEqualTo(220);
        assertThat(result.entries().subList(3, 5)).allMatch(entry -> entry.score() == 0);
    }

    @Test void findsExtraHtmlInformationWithoutLinkScriptOrDuplicatePlainText() {
        var mail = mail("GMAIL", "Dates", 1);
        mail.setContent("Some short preview");
        mail.setHtmlContent("""
                <html><head><style>.test{content:"Security alert"}</style></head>
                <body><script>account locked</script><p>Some short preview</p>
                <div style="display:none">security alert</div>
                <p>提交截止时间为<b>周五</b>&nbsp;下午三点。</p>
                <a href="https://example.invalid/private">表格</a></body></html>
                """);
        var duplicate = mail("OUTLOOK", "Short", 3);
        duplicate.setContent("New course materials");
        duplicate.setHtmlContent("<p>New course materials</p>");
        mails.flush();

        var result = digest.scan();
        assertThat(result.withBody()).isEqualTo(2);
        assertThat(result.entries().get(0).reason()).isEqualTo("DEADLINE");
        assertThat(result.entries().get(0).evidence()).contains("提交截止时间", "周五", "下午三点")
                .doesNotContain("private", "security", "script");
        assertThat(result.entries().get(1).evidence()).isEqualTo("New course materials");
    }

    @Test void honorsOnlyStillSupportedRequiredPlans() {
        var message = mail("GMAIL", "Venue", 1);
        message.setContent("Bring identification to reception.");
        var task = new MailTaskAnalyzer.Suggestion("id", "请携带证件", "", "HIGH", "REQUIRED",
                "", "Bring identification");
        existingPlans(List.of(new MailTaskPlanService.Task(task, message.getId(), "Venue", "GMAIL",
                message.getCreatedTime())));
        mails.flush();
        assertThat(digest.scan().entries().get(0).reason()).isEqualTo("ACTION");
        message.setContent("A different message.");
        mails.flush();
        assertThat(digest.scan().entries().get(0).reason()).isEqualTo("UPDATE");
    }

    @Test void handlesHtmlOnlySplitKeywordsAndMissingBodyWithoutInventingEvidence() {
        var html = mail("GMAIL", "Changes", 1);
        html.setHtmlContent("<p>Room<br>changed to 308.</p>");
        var missing = mail("OUTLOOK", "Interview invitation", 2);
        missing.setSummary("Please choose a time");
        missing.setInboxRead(true);
        mail("QQMAIL", "No action required", 1).setContent("No response required.");
        mails.flush();
        var result = digest.scan();
        assertThat(result.withBody()).isEqualTo(2);
        assertThat(result.entries()).extracting(DailyMailDigest.Entry::reason)
                .containsExactly("CHANGE", "INTERVIEW", "UPDATE");
        assertThat(result.entries().get(0).evidence()).contains("Room changed to 308");
        assertThat(result.entries().get(1).summary()).isEqualTo("Please choose a time");
        assertThat(result.entries().get(1).evidence()).isEmpty();
    }

    @Test void limitsExcerptsAndHidesVerificationCodesAndTrackingUrls() {
        var message = mail("OUTLOOK", "Security alert 123456", 1);
        message.setSummary("Your code is 123456.");
        message.setContent("Verification code 123456. https://example.invalid/secret");
        mails.flush();
        var entry = digest.scan().entries().get(0);
        assertThat(entry.reason()).isEqualTo("SECURITY");
        assertThat(entry.subject() + entry.evidence() + entry.summary()).doesNotContain("123456", "secret");
    }
}
