package com.lawdesk.changes;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.lawdesk.documents.ArchiveTestSupport;

/** LD-073: a request that waits more than three working days is reminded, once per administrator and working day. */
class ChangeRequestRemindersTest extends ArchiveTestSupport {

    @Autowired
    private ChangeRequestReminders reminders;

    @AfterEach
    void clean() {
        jdbc.update("delete from notification");
        jdbc.update("delete from user_role where user_id in (select id from app_user where username like 'ar%')");
    }

    private UUID waitingSince(String day) {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        jdbc.update("insert into user_role (user_id, role_id) select ?, id from app_role where code = 'ADMIN'", admin);
        UUID caseId = newCase(researcher);
        UUID doc = UUID.randomUUID(); // the reminder reads only the request
        jdbc.update("""
                insert into change_request (kind, target_type, target_id, case_id, target_version, reason, requested_by, requested_at)
                values ('HIDE', 'DOCUMENT', ?, ?, 0, 'it was filed in the wrong case', ?, ?::timestamptz)""", doc, caseId, researcher,
                day + " 09:00:00+03");
        return admin;
    }

    @Test
    void remindsTheAdministratorsOncePerWorkingDayAndNeverOnAClosedDay() {
        UUID admin = waitingSince("2026-12-20");
        assertThat(reminders.raise(LocalDate.of(2026, 12, 23))).isZero(); // three working days: not yet
        assertThat(reminders.raise(LocalDate.of(2026, 12, 25))).isZero(); // a Friday
        assertThat(reminders.raise(LocalDate.of(2026, 12, 24))).isPositive();
        assertThat(reminders.raise(LocalDate.of(2026, 12, 24))).isZero(); // already told today
        assertThat(count("select count(*) from notification where user_id = ? and type = 'CHANGE_REQUEST_LATE'", admin)).isOne();
        assertThat(reminders.raise(LocalDate.of(2026, 12, 27))).isPositive(); // the next working day
        assertThat(count("select count(*) from change_request_event where event = 'REMINDED'")).isEqualTo(2);
    }

    @Test
    void anApprovedHolidayDelaysTheReminderButADraftOneDoesNot() {
        UUID admin = waitingSince("2026-12-20");
        jdbc.update("""
                insert into official_holiday (holiday_on, label, legal_source, status, created_by, updated_by)
                values ('2026-12-22', 'Test holiday', 'test source', 'DRAFT', gen_random_uuid(), gen_random_uuid())""");
        assertThat(reminders.raise(LocalDate.of(2026, 12, 24))).isPositive();
        jdbc.update("delete from notification");
        jdbc.update("update official_holiday set status = 'APPROVED', approved_by = ?, approved_at = now()", admin);
        assertThat(reminders.raise(LocalDate.of(2026, 12, 24))).isZero();
        jdbc.update("delete from official_holiday");
    }
}
