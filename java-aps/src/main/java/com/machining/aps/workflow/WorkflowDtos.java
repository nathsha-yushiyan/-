package com.machining.aps.workflow;

import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public final class WorkflowDtos {
    private WorkflowDtos() {
    }

    public record CreateRequest(
            @Size(max = 32) String requestType,
            Long orderId,
            Long orderOperationId,
            @Size(max = 256) String title,
            @Size(max = 1024) String reason,
            @Size(max = 16) String resourceType,
            @Size(max = 32) String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            Double setupMinutes,
            Double unitMinutes,
            LocalDateTime requestedDueAt,
            Integer urgentLevel,
            @Size(max = 80) String requestKey
    ) {
    }

    public record DecisionRequest(@Size(max = 1024) String comment) {
    }

    public record UrgentImpactRequest(Long orderId, Integer urgentLevel) {
    }

    public record ActionView(
            long id,
            String action,
            String comment,
            Map<String, Object> detail,
            long actorUserId,
            String actorName,
            LocalDateTime createdAt
    ) {
    }

    public record RequestView(
            long id,
            String requestNo,
            String requestType,
            String entityType,
            String entityId,
            String title,
            Map<String, Object> payload,
            String status,
            long requestedBy,
            String requestedByName,
            Long decidedBy,
            String decidedByName,
            LocalDateTime decidedAt,
            String decisionComment,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            List<ActionView> actions
    ) {
    }

    public record OptionsView(
            List<OrderOption> orders,
            List<EquipmentOption> equipment,
            List<PersonOption> people,
            List<GroupOption> groups,
            boolean allResourceAllowed
    ) {
    }

    public record OrderOption(
            long id,
            String productionNo,
            String customerOrderNo,
            String productName,
            String lineCode,
            String status,
            LocalDateTime dueAt,
            LocalDateTime internalDueAt,
            int urgentLevel,
            List<OperationOption> operations
    ) {
    }

    public record OperationOption(
            long id,
            int seqNo,
            String operationName,
            double setupMinutes,
            double unitMinutes
    ) {
    }

    public record EquipmentOption(String code, String name, List<String> lineCodes) {
    }

    public record PersonOption(String code, String name, String lineCode) {
    }

    public record GroupOption(String code, String name, String lineCode) {
    }
}
