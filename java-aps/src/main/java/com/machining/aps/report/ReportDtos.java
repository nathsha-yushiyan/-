package com.machining.aps.report;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class ReportDtos {
    private ReportDtos() {
    }

    public record SubmitRequest(
            @NotNull Long operationId,
            @NotNull @Min(0) Integer goodQty,
            @NotNull @Min(0) Integer scrapQty,
            @DecimalMin(value = "0.0", inclusive = true) BigDecimal actualMinutes,
            @Size(max = 32) String equipmentCode,
            @Size(max = 32) String personCode,
            @NotBlank @Size(max = 128) String idempotencyKey,
            Long lotId,
            LocalDateTime startedAt,
            LocalDateTime endedAt,
            @Size(max = 256) String defectReason
    ) {
        public SubmitRequest(Long operationId, Integer goodQty, Integer scrapQty,
                             BigDecimal actualMinutes, String equipmentCode, String personCode,
                             String idempotencyKey) {
            this(operationId, goodQty, scrapQty, actualMinutes, equipmentCode, personCode,
                    idempotencyKey, null, null, null, null);
        }
    }

    public record SubmitResult(ReportView report, boolean duplicate) {
    }

    public record EquipmentOption(
            String code,
            String name,
            String machineGroup
    ) {
    }

    public record LotOption(
            long lotId,
            String lotNo,
            int plannedQty,
            int completedQty,
            int scrapQty,
            int remainingQty,
            String status
    ) {
    }

    public record OperationView(
            long id,
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            int seqNo,
            int lastSeqNo,
            String operationName,
            String operationGroup,
            int plannedQty,
            int completedQty,
            int scrapQty,
            int remainingQty,
            String status,
            String orderStatus,
            LocalDateTime dueAt,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode
    ) {
    }

    public record ReportView(
            long id,
            long operationId,
            long orderId,
            String productionNo,
            String customerOrderNo,
            int seqNo,
            String operationName,
            int goodQty,
            int scrapQty,
            BigDecimal actualMinutes,
            String equipmentCode,
            String equipmentName,
            String personCode,
            String personName,
            Long reporterUserId,
            String reporterName,
            LocalDateTime reportedAt,
            Long lotId,
            String lotNo,
            LocalDateTime startedAt,
            LocalDateTime endedAt,
            String defectReason
    ) {
    }
}
