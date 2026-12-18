package com.machining.aps.readiness;

import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class ReadinessDtos {
    private ReadinessDtos() {
    }

    public record ReadinessView(
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            int qty,
            String orderStatus,
            String lineCode,
            String lineName,
            LocalDateTime orderDate,
            LocalDateTime dueAt,
            LocalDateTime orderReadyAt,
            LocalDateTime materialRequiredAt,
            LocalDateTime materialCompletedAt,
            LocalDateTime programRequiredAt,
            LocalDateTime programCompletedAt,
            boolean incomingInspectionRequired,
            LocalDateTime incomingInspectionCompletedAt,
            String ownerPersonCode,
            String ownerPersonName,
            String missingReason,
            LocalDateTime updatedAt,
            boolean materialReady,
            boolean programReady,
            boolean incomingInspectionReady,
            boolean ready,
            List<String> missingConditions,
            LocalDateTime requiredAt,
            LocalDateTime lastCompletedAt,
            boolean preparationOverdue,
            boolean deliveryOverdue,
            boolean dueUrgent,
            boolean dueSoon,
            long daysToDue,
            String risk,
            String severity,
            boolean releaseBlocked,
            String releaseNotice
    ) {
    }

    public record Summary(
            long total,
            long ready,
            long notReady,
            long preparationOverdue,
            long deliveryOverdue,
            long dueUrgent,
            long dueSoon
    ) {
    }

    public record PageView(
            List<ReadinessView> items,
            long total,
            int page,
            int size,
            int pages,
            Summary summary,
            int preparationDays,
            int urgentDays,
            int warningDays,
            LocalDateTime generatedAt,
            String releaseNotice
    ) {
    }

    public record LineOption(String code, String name, String shortName) {
    }

    public record PersonOption(String code, String name, boolean active) {
    }

    public record MetaView(
            List<LineOption> lines,
            List<PersonOption> people,
            int preparationDays,
            int urgentDays,
            int warningDays,
            boolean editAllowed,
            LocalDateTime serverTime
    ) {
    }

    public record UpdateRequest(
            Boolean materialReady,
            LocalDateTime materialRequiredAt,
            LocalDateTime materialCompletedAt,
            Boolean programReady,
            LocalDateTime programRequiredAt,
            LocalDateTime programCompletedAt,
            Boolean incomingInspectionRequired,
            Boolean incomingInspectionCompleted,
            LocalDateTime incomingInspectionCompletedAt,
            @Size(max = 32, message = "责任人编号不能超过 32 个字符")
            String ownerPersonCode,
            @Size(max = 512, message = "缺料原因不能超过 512 个字符")
            String missingReason
    ) {
    }
}
