package com.lawdesk.followup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.lawdesk.documents.ArchiveTestSupport;

/**
 * LD-079: the follow-up run answers in seconds on the data of a real installation. It once raised its notifications one
 * statement at a time (about twelve thousand for six thousand cases) and took more than a minute, which the rehearsal of
 * a deployment refuses as a call that never answers.
 */
class FollowUpScaleTest extends ArchiveTestSupport {

    @Autowired
    private FollowUpRun run;

    @AfterEach
    void clean() {
        jdbc.update("delete from notification");
    }

    @Test
    void sixThousandNewCasesAreAnnouncedAndTheRepeatIsQuick() {
        UUID specialist = user("Specialist");
        UUID alternate = user("Alternate");
        jdbc.update("""
                insert into legal_case (reference_no, title, case_type, opened_on, status, primary_member_id,
                                        alternate_member_id, created_by, updated_by)
                select 'SC-' || g, 'scale ' || g, 'COMMERCIAL', '2026-01-10', 'ACTIVE', ?, ?, ?, ?
                from generate_series(1, 6000) g""", specialist, alternate, USER, USER);

        long started = System.currentTimeMillis();
        FollowUpRun.Result first = run.run();
        long firstMillis = System.currentTimeMillis() - started;
        assertThat(first.notifications()).isEqualTo(12000);
        assertThat(count("select count(*) from notification where type = 'CASE_NEW' and user_id = ?", specialist)).isEqualTo(6000);

        started = System.currentTimeMillis();
        FollowUpRun.Result again = run.run();
        long againMillis = System.currentTimeMillis() - started;
        assertThat(again.notifications()).isZero();
        // one statement per twelve thousand notifications answered in about half a second; the old loop needed eight
        assertThat(firstMillis).as("first run").isLessThan(6000);
        assertThat(againMillis).as("repeat run").isLessThan(4000);
    }
}
