package com.machining.aps.batch;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class BatchDtos {
    private BatchDtos() {
    }

    public record LotOperationView(
            long id,
            long orderOperationId,
            int seqNo,
            String operationName,
            String operationGroup,
            int plannedQty,
            int completedQty,
            int scrapQty,
            int reworkQty,
            String status,
            boolean locked,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode
    ) {
    }

    public record LotView(
            long id,
            long orderId,
            String productionNo,
            String lotNo,
            int qty,
            int completedQty,
            int scrapQty,
            int reworkQty,
            String status,
            LocalDateTime plannedStartAt,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            List<LotOperationView> operations
    ) {
    }

    public record SplitLotRequest(
            @NotNull @Min(1) Integer qty,
            Long sourceLotId,
            @Size(max = 64) String lotNo
    ) {
    }

    public record DeliveryView(
            long id,
            long orderId,
            Long lotId,
            String deliveryNo,
            int qty,
            LocalDateTime plannedShipAt,
            LocalDateTime actualShipAt,
            LocalDateTime receivedAt,
            String receiver,
            String status,
            String note
    ) {
    }

    public record CreateDeliveryRequest(
            Long lotId,
            @NotNull @Min(1) Integer qty,
            LocalDateTime plannedShipAt,
            @Size(max = 512) String note
    ) {
    }

    public record ShipRequest(
            LocalDateTime actualShipAt,
            @Size(max = 512) String note
    ) {
    }

    public record ReceiveRequest(
            LocalDateTime receivedAt,
            @Size(max = 128) String receiver
    ) {
    }
}
