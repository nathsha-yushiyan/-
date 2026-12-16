package com.yimu.aps.schedule;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Database rows for scheduling inputs and immutable run snapshots. */
public final class SchedulePersistence {
    private SchedulePersistence() {
    }

    public record ShiftRow(int weekday, int startMinute, int endMinute) {
    }

    public record CalendarExceptionRow(
            LocalDate exceptionDate,
            boolean working,
            Integer startMinute,
            Integer endMinute,
            String note
    ) {
    }

    public record SubstitutionRow(String fromGroup, String toGroup, int priority) {
    }

    public record DowntimeRow(
            long id,
            String equipmentCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            String kind,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
    }

    public record LeaveRow(
            long id,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
    }

    public record ScheduleRunRow(
            long id,
            Long parentRunId,
            String triggerType,
            String status,
            boolean baseline,
            String parametersJson,
            String metricsJson,
            String orderResultsJson,
            String validationJson,
            String note,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime publishedAt
    ) {
    }

    public record ScheduleTaskRow(
            long id,
            long runId,
            long orderId,
            long orderOperationId,
            int opIndex,
            String orderKey,
            String operationName,
            String operationGroup,
            String equipmentCode,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int standardMinutes,
            int scheduledMinutes,
            int orderQty,
            boolean preferred,
            boolean alternative,
            boolean unassigned,
            boolean locked
    ) {
    }
}
