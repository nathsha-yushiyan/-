package com.yimu.aps.schedule;

import java.time.LocalDateTime;
import java.util.List;

/** Request and response models for urgent insertion and machine failure simulation. */
public final class ReplanDtos {
    private ReplanDtos() {
    }

    public record UrgentRequest(
            String orderKey,
            String routeCode,
            String productName,
            Integer quantity,
            LocalDateTime dueAt,
            LocalDateTime baselineAt
    ) {
    }

    public record FailureRequest(
            String machineCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            LocalDateTime baselineAt
    ) {
    }

    public record ImpactView(
            String orderKey,
            LocalDateTime beforeCompletionAt,
            LocalDateTime afterCompletionAt,
            Long deltaMinutes,
            long beforeLateMinutes,
            long afterLateMinutes
    ) {
    }

    public record ComparisonView(
            int changedTasks,
            int machineChanges,
            int startChanges,
            List<ImpactView> impacts
    ) {
    }

    public record ReplanView(ScheduleDtos.RunView run, ComparisonView comparison) {
    }
}
