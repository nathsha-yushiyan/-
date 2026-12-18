package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.Metrics;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class ScheduleDtos {
    private ScheduleDtos() {
    }

    public record PreviewRequest(
            @Pattern(regexp = "MANUAL|ORDER_CHANGE|URGENT_ORDER|EQUIPMENT_FAILURE|PERSON_LEAVE",
                    message = "排产触发类型不正确")
            String triggerType,

            @Size(max = 512, message = "说明不能超过 512 个字符")
            String note,

            Long parentRunId
    ) {
    }

    public record MetricsView(
            int total,
            int active,
            int onTime,
            double onTimeRate,
            int late,
            int due3,
            int due7,
            int prepAlertCount,
            int bottleneckCount,
            int altTasks,
            int totalTasks,
            long totalScheduledMinutes,
            List<ResourceLoad> machineLoads,
            List<ResourceLoad> peopleLoads,
            List<ResourceLoad> bottlenecks
    ) {
        public static MetricsView from(Metrics metrics) {
            return new MetricsView(metrics.total(), metrics.active(), metrics.onTime(),
                    metrics.onTimeRate(), metrics.late(), metrics.due3(), metrics.due7(),
                    metrics.prepAlertCount(), metrics.bottleneckCount(), metrics.altTasks(),
                    metrics.totalTasks(), metrics.totalScheduledMinutes(),
                    metrics.machineLoads(), metrics.peopleLoads(), metrics.bottlenecks());
        }
    }

    public record RunView(
            long id,
            Long parentRunId,
            String triggerType,
            String status,
            boolean baseline,
            String note,
            LocalDateTime createdAt,
            LocalDateTime publishedAt,
            MetricsView metrics
    ) {
    }

    public record TaskView(
            long id,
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
            boolean locked,
            long lotId,
            String lotNo,
            int splitNo,
            int allocatedQty,
            String routeCode,
            boolean frozen
    ) {
        public static TaskView from(SchedulePersistence.ScheduleTaskRow row) {
            return new TaskView(row.id(), row.orderId(), row.orderOperationId(), row.opIndex(),
                    row.orderKey(), row.operationName(), row.operationGroup(),
                    row.equipmentCode(), row.personCode(), row.startAt(), row.endAt(),
                    row.standardMinutes(), row.scheduledMinutes(), row.orderQty(),
                    row.preferred(), row.alternative(), row.unassigned(), row.locked(),
                    row.lotId(), row.lotNo(), row.splitNo(), row.allocatedQty(),
                    row.routeCode(), row.frozen());
        }
    }

    public record OrderOutcomeView(
            long orderId,
            String orderKey,
            String productName,
            LocalDateTime dueAt,
            LocalDateTime internalDueAt,
            LocalDateTime orderDate,
            boolean materialReady,
            boolean programReady,
            int remainingQty,
            LocalDateTime completionAt,
            Long lateMinutes,
            String risk
    ) {
        public static OrderOutcomeView from(ScheduleModels.OrderResult result) {
            return new OrderOutcomeView(result.orderId(), result.orderKey(),
                    result.order().productName(), result.dueAt(), result.order().effectiveDueAt(),
                    result.order().orderDate(),
                    result.order().materialReady(), result.order().programReady(),
                    result.remainingQty(), result.completionAt(), result.lateMinutes(), result.risk());
        }
    }

    public record DetailView(
            RunView run,
            List<TaskView> tasks,
            List<OrderOutcomeView> orders,
            Comparison comparison
    ) {
    }

    public record CompareRequest(long baseRunId, long currentRunId) {
    }

    public record UrgentImpactView(
            long orderId,
            String orderKey,
            int beforeUrgentLevel,
            int requestedUrgentLevel,
            String priorityPolicy,
            boolean urgentLevelApplied,
            int beforeOnTime,
            int afterOnTime,
            int beforeLate,
            int afterLate,
            Comparison comparison
    ) {
    }
}
