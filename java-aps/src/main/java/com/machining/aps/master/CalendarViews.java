package com.machining.aps.master;

import java.time.LocalDate;
import java.util.List;

/** Weekly working windows and date-specific calendar overrides. */
public final class CalendarViews {
    private CalendarViews() {
    }

    public record ShiftRow(
            long id,
            int weekday,
            int startMinute,
            int endMinute,
            boolean active
    ) {
    }

    public record ExceptionRow(
            long id,
            LocalDate exceptionDate,
            boolean working,
            Integer startMinute,
            Integer endMinute,
            String note
    ) {
    }

    public record CalendarDirectory(
            List<ShiftRow> shifts,
            List<ExceptionRow> exceptions
    ) {
    }
}
