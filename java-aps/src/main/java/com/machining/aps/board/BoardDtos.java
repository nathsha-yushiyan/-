package com.machining.aps.board;

import java.time.LocalDateTime;
import java.util.List;

public final class BoardDtos {
    private BoardDtos() {
    }

    public record RunView(
            long id,
            String status,
            String flowStatus,
            LocalDateTime publishedAt,
            LocalDateTime approvedAt,
            LocalDateTime signedAt,
            String note
    ) {
    }

    public record LineOption(String code, String name, String shortName) {
    }

    public record TaskView(
            long id,
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            String lineCode,
            String lineName,
            String lotNo,
            int splitNo,
            long orderOperationId,
            int operationSeq,
            String operationName,
            String equipmentCode,
            String equipmentName,
            String equipmentGroup,
            String personCode,
            String personName,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int allocatedQty,
            int orderQty,
            int operationPlannedQty,
            int completedQty,
            int scrapQty,
            String operationStatus,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String taskStatus,
            String taskStatusLabel,
            String riskLevel,
            List<String> notices,
            boolean alternative,
            boolean unassigned,
            boolean frozen,
            LocalDateTime dueAt,
            boolean materialReady,
            boolean programReady,
            boolean incomingInspectionRequired,
            LocalDateTime incomingInspectionCompletedAt
    ) {
    }

    public record SignatureView(
            long id,
            String node,
            String status,
            String lineCode,
            String actedByName,
            LocalDateTime requestedAt,
            LocalDateTime actedAt
    ) {
    }

    public record WindowView(
            String mode,
            LocalDateTime from,
            LocalDateTime to,
            String label,
            boolean configured,
            String message
    ) {
    }

    public record Summary(
            int taskCount,
            int totalAllocatedQty,
            int runningCount,
            int plannedCount,
            int completedCount,
            int attentionCount,
            int unassignedCount
    ) {
    }

    public record BoardView(
            RunView run,
            WindowView window,
            List<LineOption> lines,
            List<TaskView> tasks,
            List<SignatureView> signatures,
            Summary summary,
            LocalDateTime serverTime,
            int refreshSeconds,
            boolean readOnly,
            String message
    ) {
    }
}
