package com.machining.aps.outsourcing;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class OutsourcingDtos {
    private OutsourcingDtos() {
    }

    public record VendorRequest(
            @NotBlank @Size(max = 128) String name,
            @Size(max = 64) String contact,
            @Size(max = 32) String phone,
            @DecimalMin(value = "0.00") BigDecimal defaultLeadDays,
            Boolean active
    ) {
    }

    public record VendorView(
            long id,
            String name,
            String contact,
            String phone,
            BigDecimal defaultLeadDays,
            boolean active,
            LocalDateTime createdAt
    ) {
    }

    public record CreateOrderRequest(
            Long orderId,
            String productionNo,
            @NotNull Long lotId,
            @JsonAlias({"operationId", "orderOperationId"}) @NotNull Long orderOperationId,
            Long vendorId,
            @Size(max = 128) String vendorName,
            @Size(max = 64) String outsourcingNo,
            @NotNull @Min(1) @JsonAlias({"quantity"}) Integer qty,
            LocalDateTime sentAt,
            LocalDateTime expectedReturnAt,
            @DecimalMin(value = "0.00") BigDecimal cost,
            @Size(max = 512) String note
    ) {
    }

    public record EventRequest(
            @Size(max = 32) @JsonAlias({"eventType", "type"}) String eventType,
            LocalDateTime eventAt,
            @Min(1) Integer qty,
            @Size(max = 512) String note
    ) {
    }

    public record CostRequest(
            @DecimalMin(value = "0.00") BigDecimal cost,
            LocalDateTime expectedReturnAt,
            @Size(max = 512) String note
    ) {
    }

    public record EventView(
            long id,
            long outsourcingOrderId,
            String eventType,
            LocalDateTime eventAt,
            Integer qty,
            String note,
            Long createdBy,
            String createdByName,
            LocalDateTime createdAt
    ) {
    }

    public record OrderView(
            long id,
            Long vendorId,
            String vendorName,
            long orderId,
            String productionNo,
            Long lotId,
            String lotNo,
            long orderOperationId,
            Integer seqNo,
            String operationName,
            String outsourcingNo,
            int qty,
            LocalDateTime sentAt,
            LocalDateTime expectedReturnAt,
            LocalDateTime returnedAt,
            LocalDateTime acceptedAt,
            String status,
            BigDecimal cost,
            String note,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            int sentQty,
            int returnedQty,
            BigDecimal cycleDays,
            boolean overdue,
            String capacityHandling,
            List<EventView> events
    ) {
    }
}
