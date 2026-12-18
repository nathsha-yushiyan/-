package com.machining.aps.quality;

import com.machining.aps.outsourcing.OutsourcingDtos.OrderView;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.ReworkDtos.ReworkView;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class TraceDtos {
    private TraceDtos() {
    }

    public record OrderInfo(
            long id,
            String productionNo,
            String customerOrderNo,
            String productName,
            int qty,
            String status,
            String lineCode,
            String routeCode,
            String sizeCode,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime createdAt
    ) {
    }

    public record LotInfo(
            long id,
            String lotNo,
            int qty,
            int completedQty,
            int scrapQty,
            int reworkQty,
            String status,
            LocalDateTime plannedStartAt,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            LocalDateTime createdAt
    ) {
    }

    public record OperationInfo(
            long id,
            int seqNo,
            String operationName,
            String operationGroup,
            String executionMode,
            boolean firstArticleRequired,
            boolean inspectionRequired,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            BigDecimal setupMinutes,
            BigDecimal unitMinutes,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode
    ) {
    }

    public record LotOperationInfo(
            long id,
            long lotId,
            long orderOperationId,
            int seqNo,
            String operationName,
            int plannedQty,
            int completedQty,
            int scrapQty,
            int reworkQty,
            String status,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode
    ) {
    }

    public record ScheduleTaskInfo(
            long id,
            long runId,
            LocalDateTime publishedAt,
            Long lotId,
            long orderOperationId,
            int seqNo,
            int splitNo,
            int allocatedQty,
            String equipmentCode,
            String equipmentName,
            String personCode,
            String personName,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int scheduledMinutes,
            boolean unassigned,
            boolean alternative,
            boolean frozen,
            boolean locked
    ) {
    }

    public record WorkReportInfo(
            long id,
            Long lotId,
            Long lotOperationId,
            long orderOperationId,
            int seqNo,
            String operationName,
            int goodQty,
            int scrapQty,
            String defectReason,
            BigDecimal actualMinutes,
            String equipmentCode,
            String personCode,
            String reporterName,
            LocalDateTime reportedAt,
            LocalDateTime startedAt,
            LocalDateTime endedAt
    ) {
    }

    public record DeliveryInfo(
            long id,
            Long lotId,
            String lotNo,
            String deliveryNo,
            int qty,
            String status,
            LocalDateTime plannedShipAt,
            LocalDateTime actualShipAt,
            LocalDateTime receivedAt,
            String receiver,
            String note,
            LocalDateTime createdAt
    ) {
    }

    public record TimelineEvent(
            LocalDateTime at,
            String category,
            Long entityId,
            Long lotId,
            Long orderOperationId,
            String title,
            String detail,
            String status
    ) {
    }

    public record TraceView(
            OrderInfo order,
            List<LotInfo> lots,
            List<OperationInfo> operations,
            List<LotOperationInfo> lotOperations,
            List<ScheduleTaskInfo> scheduleTasks,
            List<WorkReportInfo> workReports,
            List<InspectionView> inspections,
            List<ReworkView> reworkTasks,
            List<OrderView> outsourcingOrders,
            List<DeliveryInfo> deliveries,
            List<TimelineEvent> timeline,
            List<String> pendingIntegrations
    ) {
    }
}
