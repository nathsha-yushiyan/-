package com.machining.aps.kpi;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Pure calculations used by KPI responses and reconciliation tests. */
public final class KpiCalculator {
    private KpiCalculator() {
    }

    /** Returns 0..100 with two decimals; a zero/missing denominator is not 0%. */
    public static BigDecimal percent(long numerator, long denominator) {
        if (denominator <= 0) {
            return null;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal perUnit(long quantity, long denominator) {
        if (denominator <= 0) {
            return null;
        }
        return BigDecimal.valueOf(quantity)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    /** Calendar-date difference, not elapsed 24-hour periods; non-late rows are zero. */
    public static long lateCalendarDays(LocalDateTime dueAt, LocalDateTime receivedAt) {
        if (dueAt == null || receivedAt == null || !receivedAt.isAfter(dueAt)) {
            return 0L;
        }
        return ChronoUnit.DAYS.between(dueAt.toLocalDate(), receivedAt.toLocalDate());
    }

    /** Exact elapsed seconds divided by 86400, rounded only for presentation. */
    public static BigDecimal lateElapsedDays(LocalDateTime dueAt, LocalDateTime receivedAt) {
        if (dueAt == null || receivedAt == null || !receivedAt.isAfter(dueAt)) {
            return BigDecimal.ZERO.setScale(4);
        }
        return BigDecimal.valueOf(Duration.between(dueAt, receivedAt).getSeconds())
                .divide(BigDecimal.valueOf(86_400), 4, RoundingMode.HALF_UP);
    }

    /**
     * Temporary reporting definition: [endedAt, endedAt + 24h], inclusive.
     * Missing end and impossible end-after-submit values are not "late"; they
     * are excluded from the denominator and reported separately as low coverage.
     */
    public static Boolean timely24h(LocalDateTime endedAt, LocalDateTime reportedAt) {
        if (endedAt == null || reportedAt == null || reportedAt.isBefore(endedAt)) {
            return null;
        }
        return !reportedAt.isAfter(endedAt.plusHours(24));
    }
}
