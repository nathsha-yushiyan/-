package com.machining.aps.quality;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.RbacService;
import com.machining.aps.common.ApiException;
import com.machining.aps.outsourcing.OutsourcingDtos.EventView;
import com.machining.aps.outsourcing.OutsourcingDtos.OrderView;
import com.machining.aps.outsourcing.OutsourcingService;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.ReworkDtos.ReworkView;
import com.machining.aps.quality.TraceDtos.DeliveryInfo;
import com.machining.aps.quality.TraceDtos.LotInfo;
import com.machining.aps.quality.TraceDtos.LotOperationInfo;
import com.machining.aps.quality.TraceDtos.OperationInfo;
import com.machining.aps.quality.TraceDtos.OrderInfo;
import com.machining.aps.quality.TraceDtos.ScheduleTaskInfo;
import com.machining.aps.quality.TraceDtos.TimelineEvent;
import com.machining.aps.quality.TraceDtos.WorkReportInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class TraceService {
    private static final int TRACE_COLLECTION_LIMIT = 500;
    private static final List<String> PENDING_INTEGRATIONS = List.of(
            "REWORK_SCHEDULING_PENDING: 返工单尚未生成 schedule_task；追加产能占用待排产主线程接入",
            "DRAWING_NO_STORAGE_LIMITATION: sales_order 没有图号列，检验图号保存在 measured_values_json 顶层",
            "REWORK_INSPECTION_LINK_LIMITATION: rework_task 没有 quality_inspection_id 外键，"
                    + "返工与检验的展示关联按同订单/批次/工序及 REWORK 处置推断");

    private final TraceMapper traceMapper;
    private final RbacService rbacService;
    private final QualityService qualityService;
    private final ReworkService reworkService;
    private final OutsourcingService outsourcingService;

    public TraceService(TraceMapper traceMapper, RbacService rbacService,
                        QualityService qualityService, ReworkService reworkService,
                        OutsourcingService outsourcingService) {
        this.traceMapper = traceMapper;
        this.rbacService = rbacService;
        this.qualityService = qualityService;
        this.reworkService = reworkService;
        this.outsourcingService = outsourcingService;
    }

    public TraceDtos.TraceView byOrderId(long orderId) {
        OrderInfo order = traceMapper.selectOrder(orderId);
        if (order == null) {
            throw ApiException.notFound("订单不存在");
        }
        return assemble(order);
    }

    public TraceDtos.TraceView byProductionNo(String productionNo) {
        String normalized = QualityOrderAccess.trimToNull(productionNo);
        if (normalized == null) {
            throw ApiException.badRequest("productionNo 不能为空");
        }
        if (normalized.length() > 64) {
            throw ApiException.badRequest("生产编号不能超过 64 个字符");
        }
        OrderInfo order = traceMapper.selectOrderByProductionNo(normalized);
        if (order == null) {
            throw ApiException.notFound("生产编号对应的订单不存在");
        }
        return assemble(order);
    }

    private TraceDtos.TraceView assemble(OrderInfo order) {
        AppUserDetails user = CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
        if (!rbacService.canAccessLine(user, order.lineCode())) {
            throw ApiException.forbidden("TRACE_LINE_SCOPE_DENIED",
                    "不能追溯其他产线的订单");
        }

        List<LotInfo> lots = traceMapper.selectLots(order.id());
        List<OperationInfo> operations = traceMapper.selectOperations(order.id());
        List<LotOperationInfo> lotOperations = traceMapper.selectLotOperations(order.id());
        List<ScheduleTaskInfo> tasks = traceMapper.selectLatestPublishedTasks(order.id());
        List<WorkReportInfo> reports = traceMapper.selectWorkReports(order.id());
        List<InspectionView> inspections = qualityService.inspections(order.id(), null, null,
                null, null, null, TRACE_COLLECTION_LIMIT);
        List<ReworkView> rework = reworkService.list(order.id(), null, null, null,
                TRACE_COLLECTION_LIMIT);
        List<OrderView> outsourcing = outsourcingService.orders(order.id(), null, null, null,
                null, null, TRACE_COLLECTION_LIMIT);
        List<DeliveryInfo> deliveries = traceMapper.selectDeliveries(order.id());

        List<TimelineEvent> timeline = buildTimeline(order, lots, operations, tasks, reports,
                inspections, rework, outsourcing, deliveries);
        return new TraceDtos.TraceView(order, lots, operations, lotOperations, tasks, reports,
                inspections, rework, outsourcing, deliveries, timeline, PENDING_INTEGRATIONS);
    }

    private List<TimelineEvent> buildTimeline(
            OrderInfo order, List<LotInfo> lots, List<OperationInfo> operations,
            List<ScheduleTaskInfo> tasks, List<WorkReportInfo> reports,
            List<InspectionView> inspections, List<ReworkView> rework,
            List<OrderView> outsourcing, List<DeliveryInfo> deliveries) {
        List<TimelineEvent> events = new ArrayList<>();
        add(events, order.createdAt(), "ORDER", order.id(), null, null,
                "订单建立", order.productionNo() + " / " + order.productName(), order.status());

        for (LotInfo lot : lots) {
            add(events, lot.createdAt(), "LOT", lot.id(), lot.id(), null,
                    "生产批次建立", lot.lotNo() + "，数量 " + lot.qty(), lot.status());
            add(events, lot.actualEndAt(), "LOT_COMPLETED", lot.id(), lot.id(), null,
                    "批次完工", lot.lotNo() + "，合格 " + lot.completedQty()
                            + "，报废 " + lot.scrapQty(), lot.status());
        }
        for (OperationInfo operation : operations) {
            add(events, operation.actualStartAt(), "OPERATION_START", operation.id(), null,
                    operation.id(), "工序开始",
                    operation.seqNo() + " " + operation.operationName(), operation.status());
            add(events, operation.actualEndAt(), "OPERATION_END", operation.id(), null,
                    operation.id(), "工序完成",
                    operation.seqNo() + " " + operation.operationName(), operation.status());
        }
        for (ScheduleTaskInfo task : tasks) {
            String detail = "计划 " + task.startAt() + " 至 " + task.endAt()
                    + "；设备 " + nullToDash(task.equipmentCode())
                    + "；分配 " + task.allocatedQty() + " 件";
            add(events, task.startAt(), "SCHEDULE", task.id(), task.lotId(),
                    task.orderOperationId(), "已发布排产任务", detail,
                    task.unassigned() ? "UNASSIGNED" : "SCHEDULED");
        }
        for (WorkReportInfo report : reports) {
            String detail = "合格 " + report.goodQty() + "，报废 " + report.scrapQty()
                    + (report.defectReason() == null ? "" : "；原因：" + report.defectReason())
                    + "；设备 " + nullToDash(report.equipmentCode())
                    + "；人员 " + nullToDash(report.personCode());
            add(events, report.reportedAt(), "WORK_REPORT", report.id(), report.lotId(),
                    report.orderOperationId(), "生产报工", detail, null);
        }
        for (InspectionView inspection : inspections) {
            String detail = inspection.inspectionType() + " / " + inspection.result()
                    + (inspection.disposition() == null ? "" : "；处置：" + inspection.disposition())
                    + (inspection.defectReason() == null ? ""
                    : "；缺陷/报废原因：" + inspection.defectReason());
            add(events, inspection.inspectedAt(), "INSPECTION", inspection.id(),
                    inspection.lotId(), inspection.orderOperationId(),
                    "质量检验" + (inspection.drawingNo() == null ? ""
                            : " / 图号 " + inspection.drawingNo()),
                    detail, inspection.disposition() == null
                    ? inspection.result() : inspection.disposition());
        }
        for (ReworkView task : rework) {
            add(events, task.createdAt(), "REWORK", task.id(), task.lotId(),
                    task.orderOperationId(), "返工单建立",
                    "数量 " + task.qty() + "；质量损失 " + task.qualityLoss()
                            + "；原因：" + task.reason(), task.status());
            add(events, task.closedAt(), "REWORK_CLOSED", task.id(), task.lotId(),
                    task.orderOperationId(), "返工关闭", "返工数量 " + task.qty(), task.status());
        }
        for (OrderView orderView : outsourcing) {
            add(events, orderView.createdAt(), "OUTSOURCING", orderView.id(), orderView.lotId(),
                    orderView.orderOperationId(), "外协单建立",
                    orderView.outsourcingNo() + " / " + orderView.vendorName()
                            + "；数量 " + orderView.qty(), orderView.status());
            for (EventView event : orderView.events()) {
                add(events, event.eventAt(), "OUTSOURCING_" + event.eventType(),
                        event.id(), orderView.lotId(), orderView.orderOperationId(),
                        outsourcingEventTitle(event.eventType()),
                        orderView.outsourcingNo() + "；数量 " + event.qty()
                                + (event.note() == null ? "" : "；" + event.note()),
                        orderView.status());
            }
        }
        for (DeliveryInfo delivery : deliveries) {
            add(events, delivery.plannedShipAt(), "DELIVERY_PLANNED", delivery.id(),
                    delivery.lotId(), null, "计划发货",
                    delivery.deliveryNo() + "；数量 " + delivery.qty(), delivery.status());
            add(events, delivery.actualShipAt(), "DELIVERY_SHIPPED", delivery.id(),
                    delivery.lotId(), null, "实际发货",
                    delivery.deliveryNo() + "；数量 " + delivery.qty(), delivery.status());
            add(events, delivery.receivedAt(), "DELIVERY_RECEIVED", delivery.id(),
                    delivery.lotId(), null, "客户签收",
                    delivery.deliveryNo() + "；签收人 " + nullToDash(delivery.receiver()),
                    delivery.status());
        }
        events.sort(Comparator.comparing(TimelineEvent::at,
                Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(TimelineEvent::category)
                .thenComparing(event -> event.entityId() == null ? 0L : event.entityId()));
        return events;
    }

    private static void add(List<TimelineEvent> events, LocalDateTime at, String category,
                            Long entityId, Long lotId, Long operationId, String title,
                            String detail, String status) {
        if (at != null) {
            events.add(new TimelineEvent(at, category, entityId, lotId, operationId,
                    title, detail, status));
        }
    }

    private static String outsourcingEventTitle(String type) {
        return switch (type) {
            case "SENT" -> "外协发出";
            case "RETURNED" -> "外协返厂";
            case "ACCEPTED" -> "外协验收";
            default -> "外协事件 " + type;
        };
    }

    private static String nullToDash(Object value) {
        return value == null ? "-" : value.toString();
    }
}
