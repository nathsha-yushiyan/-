package com.machining.aps.order;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.batch.BatchMapper;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.PageResponse;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.master.MasterViews.RouteOperation;
import com.machining.aps.master.MasterViews.RouteSummary;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderDtos.OperationView;
import com.machining.aps.order.OrderDtos.SummaryRow;
import com.machining.aps.order.OrderDtos.UpdateRequest;
import com.machining.aps.order.OrderPersistence.NewOrderOperation;
import com.machining.aps.order.OrderPersistence.NewSalesOrder;
import com.machining.aps.order.OrderPersistence.SalesOrder;
import com.machining.aps.settings.SettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class OrderService {
    private static final String PRODUCTION_SEQUENCE = "PRODUCTION_NO";

    private final OrderMapper orderMapper;
    private final MasterMapper masterMapper;
    private final NumberSequenceMapper sequenceMapper;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final BatchMapper batchMapper;
    private final SettingsService settingsService;
    private final String productionNoPrefix;

    public OrderService(
            OrderMapper orderMapper,
            MasterMapper masterMapper,
            NumberSequenceMapper sequenceMapper,
            BusinessClock clock,
            AuditService auditService,
            BatchMapper batchMapper,
            SettingsService settingsService,
            @Value("${app.numbering.production-prefix:APS-DEMO-}") String productionNoPrefix
    ) {
        this.orderMapper = orderMapper;
        this.masterMapper = masterMapper;
        this.sequenceMapper = sequenceMapper;
        this.clock = clock;
        this.auditService = auditService;
        this.batchMapper = batchMapper;
        this.settingsService = settingsService;
        this.productionNoPrefix = productionNoPrefix;
    }

    @Transactional(readOnly = true)
    public PageResponse<SummaryRow> page(OrderQuery query) {
        List<SummaryRow> items = orderMapper.selectPage(query, query.offset(), query.size());
        long total = orderMapper.count(query);
        return PageResponse.of(items, total, query.page(), query.size());
    }

    @Transactional(readOnly = true)
    public DetailView detail(long id) {
        SummaryRow summary = orderMapper.selectSummaryById(id);
        if (summary == null) {
            throw ApiException.notFound("订单不存在");
        }
        SalesOrder header = orderMapper.selectById(id);
        List<OperationView> operations = orderMapper.selectOperationViews(id);
        return new DetailView(summary.id(), summary.customerOrderNo(), summary.productionNo(),
                summary.productName(), summary.qty(), summary.completedQty(), summary.dueAt(),
                header.plannedDueAt(), summary.orderDate(), summary.readyAt(), summary.sizeCode(),
                summary.routeCode(), summary.lineCode(), summary.lineName(),
                summary.materialReady(), summary.programReady(), summary.status(),
                summary.version(), operations);
    }

    @Transactional
    public DetailView create(CreateRequest request) {
        String routeCode = request.routeCode().trim();
        RouteSummary route = masterMapper.findActiveRouteByCode(routeCode);
        if (route == null) {
            throw ApiException.badRequest("工艺路线不存在或已停用");
        }
        List<RouteOperation> routeOperations = masterMapper.findRouteOperations(routeCode);
        if (routeOperations.isEmpty()) {
            throw ApiException.badRequest("该工艺路线还没有工序，不能下单");
        }

        LocalDateTime now = clock.now();
        LocalDateTime readyAt = request.readyAt() == null ? now : request.readyAt();
        String productionNo = trimToNull(request.productionNo());
        if (productionNo == null) {
            productionNo = nextProductionNo();
        }
        boolean materialReady = request.materialReady() == null || request.materialReady();
        boolean programReady = request.programReady() == null || request.programReady();
        int bufferMinutes = request.shippingBufferMinutes() == null
                ? settingsService.getInt("delivery.default_buffer_minutes", 0)
                : request.shippingBufferMinutes();
        String orderType = request.orderType() == null ? "NORMAL" : request.orderType();
        int urgentLevel = request.urgentLevel() == null ? 0 : request.urgentLevel();
        int requiredGoodQty = request.requiredGoodQty() == null
                ? request.qty() : request.requiredGoodQty();
        NewSalesOrder newOrder = new NewSalesOrder(
                request.customerOrderNo().trim(), productionNo, request.productName().trim(),
                request.qty(), request.dueAt(), null, now, readyAt, request.sizeCode(),
                route.code(), route.lineCode(), materialReady, programReady, "OPEN",
                trimToNull(request.customerCode()), trimToNull(request.customerLevel()),
                orderType, urgentLevel, trimToNull(request.customerPoLine()), bufferMinutes,
                request.dueAt().minusMinutes(bufferMinutes), requiredGoodQty);
        orderMapper.insert(newOrder);
        SalesOrder saved = orderMapper.selectByProductionNo(productionNo);
        if (saved == null) {
            throw new IllegalStateException("Order insert did not produce a readable row");
        }

        for (RouteOperation op : routeOperations) {
            orderMapper.insertOperation(new NewOrderOperation(saved.id(), op.seqNo(),
                    op.operationName(), op.operationGroup(), op.designatedEquipmentCode(),
                    op.setupMinutes(), op.unitMinutes(), request.qty(), 0, 0, "PENDING", false));
        }
        batchMapper.insertLot(saved.id(), "L01", request.qty());
        long lotId = batchMapper.lastInsertId();
        batchMapper.insertLotOperations(lotId, saved.id(), request.qty());
        orderMapper.insertReadiness(saved.id(), now,
                settingsService.getInt("scheduler.preparation_days", 3),
                materialReady, programReady, CurrentUser.idOrNull());
        auditService.record("ORDER_CREATED", "SALES_ORDER", saved.id(),
                java.util.Map.of("productionNo", productionNo, "qty", request.qty()));
        return detail(saved.id());
    }

    @Transactional
    public DetailView updateDeliveryAndQty(long id, UpdateRequest request) {
        SalesOrder existing = orderMapper.selectById(id);
        if (existing == null) {
            throw ApiException.notFound("订单不存在");
        }
        int reportedQty = orderMapper.maxCompletedQty(id);
        if (request.qty() < reportedQty) {
            throw ApiException.conflict("QTY_BEFORE_REPORTED",
                    "订单数量不能小于任一道工序已报工数量（当前至少 " + reportedQty + " 件）");
        }
        if (request.qty() != existing.qty() && batchMapper.selectLots(id).size() > 1) {
            throw ApiException.conflict("MULTIPLE_LOTS_QTY_UPDATE",
                    "订单已拆分多个批次，请逐批调整数量，不能直接修改订单总数量");
        }
        int changed = orderMapper.updateDelivery(id, request.qty(), request.dueAt(), request.version());
        if (changed == 0) {
            SalesOrder current = orderMapper.selectById(id);
            if (current == null) {
                throw ApiException.notFound("订单不存在");
            }
            throw ApiException.conflict("VERSION_CONFLICT",
                    "订单已被其他人修改，请刷新后再提交");
        }
        orderMapper.updateOperationPlannedQty(id, request.qty());
        if (request.qty() != existing.qty()) {
            batchMapper.setOrderLotQty(id, request.qty());
            batchMapper.setOrderLotOperationQty(id, request.qty());
        }
        auditService.record("ORDER_UPDATED", "SALES_ORDER", id,
                java.util.Map.of("qty", request.qty(), "dueAt", request.dueAt().toString()));
        return detail(id);
    }

    /**
     * #22 计划员临时调整单笔订单工序的指定机台（排产硬约束）。
     * 只影响订单快照，不回写工艺模板；已开工/锁定的工序不允许修改。
     */
    @Transactional
    public DetailView updateDesignatedEquipment(long orderId, int seqNo, String rawEquipmentCode) {
        SalesOrder existing = orderMapper.selectById(orderId);
        if (existing == null) {
            throw ApiException.notFound("订单不存在");
        }
        OrderPersistence.OrderOperation operation = orderMapper.selectOperations(orderId).stream()
                .filter(op -> op.seqNo() == seqNo)
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("订单没有该序号的工序：" + seqNo));
        if (operation.locked() || operation.completedQty() > 0 || operation.scrapQty() > 0) {
            throw ApiException.conflict("OPERATION_STARTED",
                    "该工序已开工或已锁定，不能修改指定机台；如需调整请先处理现场任务");
        }
        String equipmentCode = trimToNull(rawEquipmentCode);
        if (equipmentCode != null) {
            var equipment = masterMapper.findEquipmentByCode(equipmentCode);
            if (equipment == null) {
                throw ApiException.badRequest("指定机台不存在：" + equipmentCode);
            }
            if (!equipment.active()) {
                throw ApiException.badRequest("指定机台已停用：" + equipmentCode);
            }
        }
        int changed = orderMapper.updateOperationDesignatedEquipment(orderId, seqNo, equipmentCode);
        if (changed != 1) {
            throw ApiException.conflict("OPERATION_CHANGED", "工序已发生变化，请刷新后重新提交");
        }
        auditService.record("ORDER_DESIGNATED_EQUIPMENT_CHANGED", "SALES_ORDER", orderId,
                java.util.Map.of(
                        "seqNo", seqNo,
                        "from", operation.designatedEquipmentCode() == null
                                ? "" : operation.designatedEquipmentCode(),
                        "to", equipmentCode == null ? "" : equipmentCode));
        return detail(orderId);
    }

    private String nextProductionNo() {
        Long next = sequenceMapper.lockNextValue(PRODUCTION_SEQUENCE);
        if (next == null) {
            throw new IllegalStateException("Missing number sequence: " + PRODUCTION_SEQUENCE);
        }
        int changed = sequenceMapper.increment(PRODUCTION_SEQUENCE);
        if (changed != 1) {
            throw new IllegalStateException("Could not advance number sequence: " + PRODUCTION_SEQUENCE);
        }
        return productionNoPrefix + String.format("%06d", next);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
