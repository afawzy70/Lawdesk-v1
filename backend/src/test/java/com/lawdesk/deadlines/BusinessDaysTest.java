package com.lawdesk.deadlines;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** LD-073: Friday, Saturday and the approved holidays do not count as working days, anywhere in the system. */
class BusinessDaysTest {

    private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 20);

    @Test
    void fridayAndSaturdayAreClosed() {
        assertThat(BusinessDays.weekend(LocalDate.of(2026, 12, 25))).isTrue();
        assertThat(BusinessDays.weekend(LocalDate.of(2026, 12, 26))).isTrue();
        assertThat(BusinessDays.weekend(LocalDate.of(2026, 12, 27))).isFalse();
        assertThat(BusinessDays.between(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 27), Set.of())).isOne();
    }

    @Test
    void anApprovedHolidayDoesNotCountEitherAndTheCountsAreConsistent() {
        Set<LocalDate> holidays = Set.of(LocalDate.of(2026, 12, 22));
        assertThat(BusinessDays.between(SUNDAY, LocalDate.of(2026, 12, 24), Set.of())).isEqualTo(4);
        assertThat(BusinessDays.between(SUNDAY, LocalDate.of(2026, 12, 24), holidays)).isEqualTo(3);
        assertThat(BusinessDays.between(SUNDAY, SUNDAY, holidays)).isZero();
        assertThat(BusinessDays.between(SUNDAY, SUNDAY.minusDays(3), holidays)).isZero();
        assertThat(BusinessDays.plus(SUNDAY, 3, Set.of())).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(BusinessDays.plus(SUNDAY, 3, holidays)).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(BusinessDays.plus(LocalDate.of(2026, 12, 24), 1, Set.of())).isEqualTo(LocalDate.of(2026, 12, 27));
        assertThat(BusinessDays.plus(SUNDAY, 0, holidays)).isEqualTo(SUNDAY);
        assertThat(BusinessDays.open(LocalDate.of(2026, 12, 22), holidays)).isFalse();
    }
}
