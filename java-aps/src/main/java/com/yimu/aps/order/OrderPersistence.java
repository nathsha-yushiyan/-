package com.yimu.aps.order;

import java.time.LocalDateTime;

/** Database rows used by the order transaction and scheduler adapter. */
public final class OrderPersistence {
    private OrderPersistence() {
    }

    public record SalesOrder(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            boolean materialReady,
            boolean programReady,
            String status,
            int version
    ) {
    }

    public record NewSalesOrder(
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            boolean materialReady,
            boolean programReady,
            String status
    ) {
    }

    public record OrderOperation(
            long id,
            long orderId,
            int seqNo,
            String operationName,
            String operationGroup,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            boolean locked,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode,
            int version
    ) {
    }

    public record NewOrderOperation(
            long orderId,
            int seqNo,
            String operationName,
            String operationGroup,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            boolean locked
    ) {
    }
}
