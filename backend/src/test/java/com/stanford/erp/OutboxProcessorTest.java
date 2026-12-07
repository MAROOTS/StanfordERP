package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stanford.erp.platform.outbox.OutboxProcessor;
import com.stanford.erp.platform.outbox.OutboxProperties;
import com.stanford.erp.platform.outbox.OutboxService;
import com.stanford.erp.support.RecordingEmailSender;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;

class OutboxProcessorTest extends AbstractPostgresTest {

    @Autowired OutboxService outbox;
    @Autowired OutboxProcessor processor;
    @Autowired OutboxProperties props;
    @Autowired RecordingEmailSender mail;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void isolate() {
        mail.clear();
        jdbc.update("update platform.outbox_events set status = 'SENT' where status in ('PENDING', 'PROCESSING')");
    }

    @AfterEach
    void cleanUp() {
        mail.clear();
    }

    private String enqueueEmail() {
        String to = "out-" + UUID.randomUUID() + "@example.com";
        txTemplate.executeWithoutResult(s -> outbox.enqueue("email.send",
                Map.of("to", to, "subject", "Hello", "text", "secret link", "html", "<p>secret link</p>")));
        return to;
    }

    private UUID idOf(String to) {
        return jdbc.queryForObject("select id from platform.outbox_events where payload->>'to' = ?", UUID.class, to);
    }

    @Test
    void deliversAQueuedEmailOnceAndRedactsThePayload() {
        String to = enqueueEmail();
        UUID id = idOf(to);

        assertThat(processor.processBatch()).isEqualTo(1);
        assertThat(mail.sentTo(to)).hasSize(1);
        assertThat(jdbc.queryForObject("select status from platform.outbox_events where id = ?", String.class, id))
                .isEqualTo("SENT");
        assertThat(jdbc.queryForObject("select payload::text from platform.outbox_events where id = ?",
                String.class, id)).doesNotContain("secret").contains("redacted");

        assertThat(processor.processBatch()).isZero();   // never sent twice
        assertThat(mail.sentTo(to)).hasSize(1);
    }

    @Test
    void enqueueingOutsideATransactionIsRefused() {
        assertThatThrownBy(() -> outbox.enqueue("email.send", Map.of("to", "x")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aRolledBackTransactionLeavesNoEvent() {
        String to = "rolled-" + UUID.randomUUID() + "@example.com";
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(s -> {
            outbox.enqueue("email.send", Map.of("to", to, "subject", "s", "text", "t", "html", "h"));
            throw new IllegalStateException("business failure");
        })).isInstanceOf(IllegalStateException.class);

        Integer count = jdbc.queryForObject("select count(*) from platform.outbox_events where payload->>'to' = ?",
                Integer.class, to);
        assertThat(count).isZero();
    }

    @Test
    void failuresRetryWithBackoffAndEndAsDead() {
        mail.failNext(1000);
        String to = enqueueEmail();
        UUID id = idOf(to);

        for (int attempt = 1; attempt <= props.maxAttempts(); attempt++) {
            assertThat(processor.processBatch()).isEqualTo(1);
            String status = jdbc.queryForObject("select status from platform.outbox_events where id = ?",
                    String.class, id);
            if (attempt < props.maxAttempts()) {
                assertThat(status).isEqualTo("PENDING");
                Boolean scheduledLater = jdbc.queryForObject(
                        "select next_attempt_at > now() from platform.outbox_events where id = ?", Boolean.class, id);
                assertThat(scheduledLater).isTrue();
                jdbc.update("update platform.outbox_events set next_attempt_at = now() where id = ?", id); // fast-forward
            } else {
                assertThat(status).isEqualTo("DEAD");
            }
        }
        assertThat(jdbc.queryForObject("select last_error from platform.outbox_events where id = ?",
                String.class, id)).contains("smtp down");
        assertThat(mail.sentTo(to)).isEmpty();
        assertThat(processor.processBatch()).isZero();   // dead events are left alone
    }
}