package com.machining.aps.quality;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class ReworkDtos {
    private ReworkDtos() {
    }

    public record CreateRequest(
            Long orderId,
            String productionNo,
            @NotNull Long lotId,
            @JsonAlias({"operationId", "orderOperationId"}) @NotNull Long orderOperationId,
            Long lotOperationId,
            @JsonAlias({"reportId", "sourceWorkReportId"}) Long sourceReportId,
            @JsonAlias({"inspectionId"}) Long qualityInspectionId,
            @JsonAlias({"requestKey", "idempotencyKey"}) @Size(max = 128) String requestId,
            @NotBlank @Size(max = 512) String reason,
            @NotNull @Min(1) @JsonAlias({"quantity"}) Integer qty,
            @DecimalMin(value = "0.00") @JsonAlias({"lossAmount"}) BigDecimal qualityLoss,
            @Size(max = 32) String routeCode,
            @DecimalMin(value = "0.00") BigDecimal setupMinutes,
            @DecimalMin(value = "0.00") BigDecimal unitMinutes
    ) {
    }

    public record StatusRequest(
            @NotBlank @Size(max = 16) String status,
            @Size(max = 16) String expectedStatus
    ) {
    }

    public record ConfirmRequest(
            @Min(1) Integer qty,
            @DecimalMin(value = "0.00") @JsonAlias({"lossAmount"}) BigDecimal qualityLoss,
            @Size(max = 32) String routeCode,
            @DecimalMin(value = "0.00") BigDecimal setupMinutes,
            @DecimalMin(value = "0.00") BigDecimal unitMinutes,
            @Size(max = 512) String reason,
            @Size(max = 16) String expectedStatus
    ) {
    }

    public record ReworkView(
            long id,
            long orderId,
            String productionNo,
            Long lotId,
            String lotNo,
            long orderOperationId,
            Long lotOperationId,
            Long sourceReportId,
            Long qualityInspectionId,
            String reason,
            int qty,
            BigDecimal qualityLoss,
            String routeCode,
            BigDecimal setupMinutes,
            BigDecimal unitMinutes,
            String status,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime closedAt,
            Long confirmedBy,
            LocalDateTime confirmedAt,
            boolean capacityTaskCreated,
            String schedulingStatus
    ) {
    }
}
