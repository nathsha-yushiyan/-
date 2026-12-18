package com.machining.aps.master;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public final class CalendarRequests {
    private CalendarRequests() {
    }

    public record ShiftRequest(
            @Min(1) @Max(7) int weekday,
            @Min(0) @Max(1439) int startMinute,
            @Min(1) @Max(2880) int endMinute,
            boolean active
    ) {
    }

    public record ExceptionRequest(
            @NotNull LocalDate exceptionDate,
            boolean working,
            @Min(0) @Max(1439) Integer startMinute,
            @Min(1) @Max(2880) Integer endMinute,
            @Size(max = 256) String note
    ) {
    }
}
