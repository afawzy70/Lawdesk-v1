package com.lawdesk.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.lawdesk.documents.ArchiveTestSupport;

/** LD-079: raising many notifications at once keeps the rules of raising one. */
class NotificationPublishAllTest extends ArchiveTestSupport {

    @Autowired
    private NotificationPublisher publisher;

    @AfterEach
    void clean() {
        jdbc.update("delete from notification");
        jdbc.update("delete from notification_preference");
    }

    private NotificationPublisher.Item item(UUID user, UUID caseId, String ref, String token) {
        return new NotificationPublisher.Item(user, NotificationTypes.CASE_NEW, caseId, ref, Map.of("caseReferenceNo", "LD-1"), token);
    }

    @Test
    void storesOnceSkipsWhatIsSwitchedOffUnknownUsersAndRepeats() {
        UUID kept = user("Kept");
        UUID off = user("Off");
        UUID caseId = newCase(kept);
        jdbc.update("insert into notification_preference (user_id, type, enabled) values (?, ?, false)", off, NotificationTypes.CASE_NEW);

        int stored = publisher.publishAll(List.of(item(kept, caseId, "CASE:1", null), item(off, caseId, "CASE:1", null),
                item(UUID.randomUUID(), caseId, "CASE:1", null), item(null, caseId, "CASE:1", null),
                item(kept, null, "CASE:2", null), item(kept, caseId, "CASE:1", null), item(kept, caseId, "CASE:1", "t2")));

        // the user who switched it off, the unknown user, nobody, and the same notification twice are not stored; a new token is
        assertThat(stored).isEqualTo(3);
        assertThat(count("select count(*) from notification where user_id = ?", kept)).isEqualTo(3);
        assertThat(count("select count(*) from notification where user_id = ?", off)).isZero();
        assertThat(count("select count(*) from notification where case_id is null and record_ref = 'CASE:2'")).isOne();
        assertThat(jdbc.queryForObject("select params ->> 'caseReferenceNo' from notification where record_ref = 'CASE:2'", String.class))
                .isEqualTo("LD-1");
        // the same identity as one raised singly: raising it that way afterwards adds nothing
        assertThat(publisher.publish(kept, NotificationTypes.CASE_NEW, caseId, "CASE:1", Map.of("caseReferenceNo", "LD-1"))).isFalse();
        assertThat(publisher.publishAll(List.of())).isZero();
    }

    @Test
    void splitsALargeListIntoStatementsWithoutLosingAny() {
        UUID user = user("Many");
        UUID caseId = newCase(user);
        List<NotificationPublisher.Item> items = java.util.stream.IntStream.range(0, 4500)
                .mapToObj(i -> item(user, caseId, "CASE:" + i, null)).toList();
        assertThat(publisher.publishAll(items)).isEqualTo(4500);
        assertThat(publisher.publishAll(items)).isZero();
    }

    @Test
    void aFailingBatchIsLoggedAndThrownNeverSwallowed() {
        UUID user = user("Bad");
        UUID caseId = newCase(user);
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(NotificationPublisher.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender = new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            NotificationPublisher.Item bad = new NotificationPublisher.Item(user, "not a valid type", caseId, "CASE:9", Map.of(), null);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> publisher.publishAll(List.of(bad)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(appender.list).anySatisfy(e -> {
                assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
                assertThat(e.getFormattedMessage()).contains("notification batch of 1 failed");
            });
            assertThat(count("select count(*) from notification where record_ref = 'CASE:9'")).isZero();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
