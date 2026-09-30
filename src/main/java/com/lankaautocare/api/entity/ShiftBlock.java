package com.lankaautocare.api.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

// The three 8-hour roster blocks. A shift's date is the day the block starts,
// so AFTERNOON on the 5th runs 16:00 on the 5th to 00:00 on the 6th.
public enum ShiftBlock {
    NIGHT(LocalTime.MIDNIGHT),
    MORNING(LocalTime.of(8, 0)),
    AFTERNOON(LocalTime.of(16, 0));

    public static final int HOURS = 8;

    private final LocalTime start;

    ShiftBlock(LocalTime start) {
        this.start = start;
    }

    public LocalTime getStart() {
        return start;
    }

    public LocalDateTime startOn(LocalDate date) {
        return date.atTime(start);
    }

    public LocalDateTime endOn(LocalDate date) {
        return startOn(date).plusHours(HOURS);
    }

    public static ShiftBlock parse(String value) {
        try {
            return ShiftBlock.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Shift block must be MORNING, AFTERNOON or NIGHT.");
        }
    }
}
