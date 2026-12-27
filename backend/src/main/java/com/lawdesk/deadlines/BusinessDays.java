package com.lawdesk.deadlines;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Working days as the whole system counts them (LD-073): Friday and Saturday are closed, and so is every official holiday the
 * system administrator approved in the holiday table. A holiday still in draft, or retired, does not close a day.
 */
@Component
public class BusinessDays {

    private final JdbcClient jdbc;

    BusinessDays(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean weekend(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.FRIDAY || day.getDayOfWeek() == DayOfWeek.SATURDAY;
    }

    public static boolean open(LocalDate day, Set<LocalDate> holidays) {
        return !weekend(day) && !holidays.contains(day);
    }

    /** The working days after {@code from} up to and including {@code to}; zero when {@code to} is not after {@code from}. */
    public static int between(LocalDate from, LocalDate to, Set<LocalDate> holidays) {
        int days = 0;
        for (LocalDate day = from.plusDays(1); !day.isAfter(to); day = day.plusDays(1)) {
            if (open(day, holidays)) {
                days++;
            }
        }
        return days;
    }

    /** The day that is {@code days} working days after {@code from}. */
    public static LocalDate plus(LocalDate from, int days, Set<LocalDate> holidays) {
        LocalDate day = from;
        int left = days;
        while (left > 0) {
            day = day.plusDays(1);
            if (open(day, holidays)) {
                left--;
            }
        }
        return day;
    }

    /** The official holidays that are approved now. */
    public Set<LocalDate> approvedHolidays() {
        return jdbc.sql("select holiday_on from official_holiday where status = 'APPROVED'").query(LocalDate.class).list()
                .stream().collect(Collectors.toUnmodifiableSet());
    }

    public int between(LocalDate from, LocalDate to) {
        return between(from, to, approvedHolidays());
    }
}
