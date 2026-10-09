package com.lankaautocare.api.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StaffShiftTest {

    private static StaffShift morningOn(LocalDate date) {
        StaffShift s = new StaffShift();
        s.setShiftDate(date);
        s.setShiftType("MORNING");
        return s;
    }

    @Test
    void plannedAheadCountsFromTheBlockStart() {
        LocalDate day = LocalDate.of(2026, 10, 9);
        StaffShift s = morningOn(day);
        s.setRosteredAt(day.minusDays(2).atTime(15, 0));
        assertEquals(day.atTime(8, 0), s.getExpectedStart());
    }

    @Test
    void addedAfterTheBlockStartedCountsFromWhenItWasAdded() {
        LocalDate day = LocalDate.of(2026, 10, 9);
        StaffShift s = morningOn(day);
        LocalDateTime added = day.atTime(12, 57, 32);
        s.setRosteredAt(added);
        assertEquals(added, s.getExpectedStart());
    }

    @Test
    void oldRowsWithoutRosteredAtKeepTheBlockStart() {
        LocalDate day = LocalDate.of(2026, 10, 9);
        assertEquals(day.atTime(8, 0), morningOn(day).getExpectedStart());
    }
}
