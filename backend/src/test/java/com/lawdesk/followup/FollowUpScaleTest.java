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
        // Measured here: 1.3-1.5 s first and 0.5-0.6 s repeat; the old loop needed 15 s and 8 s. The limits are a guard against the old
        // loop, with room for a runner about twice as slow: 10 s and 4 s.
        assertThat(firstMillis).as("first run").isLessThan(10_000);
        assertThat(againMillis).as("repeat run").isLessThan(4000);
    }

    @Test
    void sixThousandHearingsWithoutANextDateDoNotMakeTheRunSlow() {
        UUID specialist = user("Specialist");
        UUID alternate = user("Alternate");
        jdbc.update("""
                insert into legal_case (reference_no, title, case_type, opened_on, status, primary_member_id,
                                        alternate_member_id, created_by, updated_by)
                select 'SH-' || g, 'scale ' || g, 'COMMERCIAL', '2026-01-10', 'ACTIVE', ?, ?, ?, ?
                from generate_series(1, 6000) g""", specialist, alternate, USER, USER);
        UUID court = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, created_by, updated_by)
                values ('SCALE', 'scale', 'scale', 'FIRST_INSTANCE', ?, ?) returning id""", UUID.class, USER, USER);
        jdbc.update("""
                insert into proceeding (case_id, stage, court_id, court_case_number, court_case_year, filing_date, created_by, updated_by)
                select id, 'FIRST_INSTANCE', ?, reference_no, 2026, '2026-01-10', ?, ? from legal_case where reference_no like 'SH-%'""",
                court, USER, USER);
        jdbc.update("""
                insert into hearing (case_id, proceeding_id, hearing_date, purpose, status, no_next_date, no_next_date_reason,
                                     follow_up_flag, responsible_member_id, result_recorded_at, result_recorded_by, created_by, updated_by)
                select p.case_id, p.id, '2026-02-01', 'OTHER', 'ADJOURNED', true, 'no date', true, ?, now(), ?, ?, ?
                from proceeding p join legal_case c on c.id = p.case_id where c.reference_no like 'SH-%'""",
                specialist, USER, USER, USER);
        jdbc.update("""
                insert into hearing (case_id, proceeding_id, hearing_date, purpose, status, created_by, updated_by)
                select p.case_id, p.id, '2026-03-01', 'OTHER', 'SCHEDULED', ?, ?
                from proceeding p join legal_case c on c.id = p.case_id where c.reference_no like 'SH-%'""", USER, USER);

        long started = System.currentTimeMillis();
        run.run();
        long firstMillis = System.currentTimeMillis() - started;
        started = System.currentTimeMillis();
        FollowUpRun.Result again = run.run();
        long againMillis = System.currentTimeMillis() - started;
        assertThat(again.notifications()).isZero();
        // Six thousand hearings flagged for follow-up took 20 s the first time and 11 s again, one statement set each. Measured now:
        // 3.4-4.5 s first and 1.3-1.4 s repeat, up to 7.6 s and 2.4 s on a runner 1.7 times slower (a loaded CI runner took 12.2 s where a
        // developer machine took 7.1 s). 15 s and 8 s still fail the old loop and do not depend on the runner.
        assertThat(firstMillis).as("first run").isLessThan(15_000);
        assertThat(againMillis).as("repeat run").isLessThan(8000);
        assertThat(count("select count(*) from notification where type = 'HEARING_NO_NEXT_DATE'")).isEqualTo(6000);
    }
}
