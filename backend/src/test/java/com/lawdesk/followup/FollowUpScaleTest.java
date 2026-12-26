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
        // six thousand hearings flagged for follow-up took 20 s the first time and 11 s again, one statement set each
        assertThat(firstMillis).as("first run").isLessThan(8000);
        assertThat(againMillis).as("repeat run").isLessThan(4000);
        assertThat(count("select count(*) from notification where type = 'HEARING_NO_NEXT_DATE'")).isEqualTo(6000);
    }
}
