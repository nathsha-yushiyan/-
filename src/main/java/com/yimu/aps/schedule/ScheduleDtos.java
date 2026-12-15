package com.yimu.aps.schedule;

import java.time.LocalDateTime;
import java.util.List;

/** JSON models for the scheduling page. */
public final class ScheduleDtos {
    private ScheduleDtos() {
    }

    public record RunView(
            LocalDateTime generatedAt,
            Long runId,
            int orderCount,
            int totalTasks,
            int assignedTasks,
            int unassignedTasks,
            int lateOrders,
            int due3Orders,
            int due7Orders,
            double onTimeRate,
            List<TaskView> tasks,
            List<OrderOutcomeView> orders,
            List<LoadView> machineLoads
    ) {
    }

    public record TaskView(
            long orderId,
            String orderKey,
            int operationIndex,
            String operationName,
            String operationGroup,
            String machineCode,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int durationMinutes,
            int qty,
            boolean preferred,
            boolean alternative,
            boolean unassigned,
            boolean locked
    ) {
    }

    public record OrderOutcomeView(
            long orderId,
            String orderKey,
            int remainingQty,
            LocalDateTime dueAt,
            LocalDateTime completionAt,
            Long lateMinutes,
            String risk
    ) {
    }

    public record LoadView(
            String code,
            String name,
            String group,
            int capacityMinutes,
            long scheduledMinutes,
            double utilization,
            boolean bottleneck
    ) {
    }
}
