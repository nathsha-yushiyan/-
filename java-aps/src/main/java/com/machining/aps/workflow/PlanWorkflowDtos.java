package com.machining.aps.workflow;

import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class PlanWorkflowDtos {
    private PlanWorkflowDtos() {
    }

    public record DecisionRequest(
            @Size(max = 1024, message = "审批意见不能超过 1024 个字符")
            String comment
    ) {
    }

    public record SignRequest(
            String lineCode,
            @Size(max = 1024, message = "签收意见不能超过 1024 个字符")
            String comment
    ) {
    }

    public record ApprovalView(
            long id,
            long runId,
            String node,
            String status,
            String lineCode,
            String comment,
            Long requestedBy,
            String requestedByName,
            Long actedBy,
            String actedByName,
            LocalDateTime requestedAt,
            LocalDateTime actedAt
    ) {
    }

    public record PlanRunView(
            long id,
            String status,
            String flowStatus,
            String note,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime submittedAt,
            LocalDateTime approvedAt,
            LocalDateTime signedAt,
            LocalDateTime publishedAt
    ) {
    }

    public record PlanFlowView(
            PlanRunView run,
            boolean approvalEnabled,
            boolean signRequired,
            List<ApprovalView> approvals,
            List<String> pendingLineCodes
    ) {
    }
}
