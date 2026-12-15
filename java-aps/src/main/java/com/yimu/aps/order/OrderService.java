package com.yimu.aps.order;

import com.yimu.aps.audit.AuditService;
import com.yimu.aps.common.ApiException;
import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.common.PageResponse;
import com.yimu.aps.master.MasterMapper;
import com.yimu.aps.master.MasterViews.RouteOperation;
import com.yimu.aps.master.MasterViews.RouteSummary;
import com.yimu.aps.order.OrderDtos.CreateRequest;
import com.yimu.aps.order.OrderDtos.DetailView;
import com.yimu.aps.order.OrderDtos.OperationView;
import com.yimu.aps.order.OrderDtos.SummaryRow;
import com.yimu.aps.order.OrderDtos.UpdateRequest;
import com.yimu.aps.order.OrderPersistence.NewOrderOperation;
import com.yimu.aps.order.OrderPersistence.NewSalesOrder;
import com.yimu.aps.order.OrderPersistence.SalesOrder;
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
    private final String productionNoPrefix;

    public OrderService(
            OrderMapper orderMapper,
            MasterMapper masterMapper,
            NumberSequenceMapper sequenceMapper,
            BusinessClock clock,
            AuditService auditService,
            @Value("${app.numbering.production-prefix:YM-DEMO-}") String productionNoPrefix
    ) {
        this.orderMapper = orderMapper;
        this.masterMapper = masterMapper;
        this.sequenceMapper = sequenceMapper;
        this.clock = clock;
        this.auditService = auditService;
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
        NewSalesOrder newOrder = new NewSalesOrder(
                request.customerOrderNo().trim(), productionNo, request.productName().trim(),
                request.qty(), request.dueAt(), null, now, readyAt, request.sizeCode(),
                route.code(), route.lineCode(),
                request.materialReady() == null || request.materialReady(),
                request.programReady() == null || request.programReady(),
                "OPEN");
        orderMapper.insert(newOrder);
        SalesOrder saved = orderMapper.selectByProductionNo(productionNo);
        if (saved == null) {
            throw new IllegalStateException("Order insert did not produce a readable row");
        }

        for (RouteOperation op : routeOperations) {
            orderMapper.insertOperation(new NewOrderOperation(saved.id(), op.seqNo(),
                    op.operationName(), op.operationGroup(), op.setupMinutes(),
                    op.unitMinutes(), request.qty(), 0, 0, "PENDING", false));
        }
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
        auditService.record("ORDER_UPDATED", "SALES_ORDER", id,
                java.util.Map.of("qty", request.qty(), "dueAt", request.dueAt().toString()));
        return detail(id);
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
