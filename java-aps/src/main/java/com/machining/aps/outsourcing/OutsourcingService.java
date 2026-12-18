package com.machining.aps.outsourcing;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.quality.QualityDtos.CreateInspectionRequest;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.QualityDtos.OrderContext;
import com.machining.aps.quality.QualityDtos.OrderOption;
import com.machining.aps.quality.QualityMapper;
import com.machining.aps.quality.QualityMapper.LotOperationRow;
import com.machining.aps.quality.QualityMapper.LotRow;
import com.machining.aps.quality.QualityMapper.OperationRow;
import com.machining.aps.quality.OutsourcingReturnGate;
import com.machining.aps.quality.QualityOrderAccess;
import com.machining.aps.quality.QualityOrderAccess.OrderScope;
import com.machining.aps.quality.QualityService;
import com.machining.aps.report.ReportMapper;
import com.machining.aps.report.ReportPersistence.LockedLotOperation;
import com.machining.aps.report.ReportPersistence.LockedOperation;
import com.machining.aps.outsourcing.OutsourcingDtos.CostRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.CreateOrderRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.EventRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.EventView;
import com.machining.aps.outsourcing.OutsourcingDtos.OrderView;
import com.machining.aps.outsourcing.OutsourcingDtos.VendorRequest;
import com.machining.aps.outsourcing.OutsourcingDtos.VendorView;
import com.machining.aps.outsourcing.OutsourcingMapper.OrderRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class OutsourcingService {
    private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
    private static final Set<String> ORDER_STATUSES = Set.of(
            "PLANNED", "SENT", "PARTIALLY_RETURNED", "RETURNED", "ACCEPTED", "CANCELLED");

    private final OutsourcingMapper outsourcingMapper;
    private final QualityMapper qualityMapper;
    private final QualityOrderAccess orderAccess;
    private final QualityService qualityService;
    private final ReportMapper reportMapper;
    private final OutsourcingReturnGate returnGate;
    private final BusinessClock clock;
    private final AuditService auditService;

    public OutsourcingService(OutsourcingMapper outsourcingMapper, QualityMapper qualityMapper,
                              QualityOrderAccess orderAccess, QualityService qualityService,
                              ReportMapper reportMapper, OutsourcingReturnGate returnGate,
                              BusinessClock clock, AuditService auditService) {
        this.outsourcingMapper = outsourcingMapper;
        this.qualityMapper = qualityMapper;
        this.orderAccess = orderAccess;
        this.qualityService = qualityService;
        this.reportMapper = reportMapper;
        this.returnGate = returnGate;
        this.clock = clock;
        this.auditService = auditService;
    }

    public List<VendorView> vendors(boolean includeInactive, String keyword) {
        return outsourcingMapper.selectVendors(includeInactive,
                QualityOrderAccess.trimToNull(keyword));
    }

    @Transactional
    public VendorView createVendor(VendorRequest request) {
        orderAccess.requireUser();
        String name = requiredName(request.name());
        BigDecimal leadDays = request.defaultLeadDays() == null
                ? new BigDecimal("3") : validateLeadDays(request.defaultLeadDays());
        boolean active = request.active() == null || request.active();
        outsourcingMapper.insertVendor(name, trimToNull(request.contact()),
                trimToNull(request.phone()), leadDays, active);
        long id = outsourcingMapper.lastInsertId();
        auditService.record("OUTSOURCING_VENDOR_CREATED", "OUTSOURCING_VENDOR", id,
                Map.of("name", name, "active", active));
        return outsourcingMapper.selectVendor(id);
    }

    @Transactional
    public VendorView updateVendor(long id, VendorRequest request) {
        orderAccess.requireUser();
        VendorView existing = outsourcingMapper.lockVendor(id);
        if (existing == null) {
            throw ApiException.notFound("外协厂商不存在");
        }
        String name = requiredName(request.name());
        BigDecimal leadDays = request.defaultLeadDays() == null
                ? existing.defaultLeadDays() : validateLeadDays(request.defaultLeadDays());
        boolean active = request.active() == null ? existing.active() : request.active();
        int updated = outsourcingMapper.updateVendor(id, name, trimToNull(request.contact()),
                trimToNull(request.phone()), leadDays, active);
        if (updated != 1) {
            throw new IllegalStateException("Vendor update did not affect one row");
        }
        auditService.record("OUTSOURCING_VENDOR_UPDATED", "OUTSOURCING_VENDOR", id,
                Map.of("name", name, "active", active));
        return outsourcingMapper.selectVendor(id);
    }

    @Transactional
    public VendorView deactivateVendor(long id) {
        orderAccess.requireUser();
        VendorView existing = outsourcingMapper.lockVendor(id);
        if (existing == null) {
            throw ApiException.notFound("外协厂商不存在");
        }
        if (existing.active()) {
            outsourcingMapper.deactivateVendor(id);
            auditService.record("OUTSOURCING_VENDOR_DEACTIVATED", "OUTSOURCING_VENDOR", id,
                    Map.of("name", existing.name()));
        }
        return outsourcingMapper.selectVendor(id);
    }

    public List<OrderOption> orderOptions(String keyword, int limit) {
        return qualityService.orders(keyword, limit);
    }

    public OrderContext orderContext(long orderId) {
        return qualityService.context(orderId);
    }

    @Transactional
    public OrderView createOrder(CreateOrderRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        OrderScope order = orderAccess.resolveAccessibleOrder(request.orderId(), request.productionNo());
        LotRow lot = qualityMapper.findLot(order.id(), request.lotId());
        if (lot == null) {
            throw ApiException.badRequest("批次不存在或不属于该订单");
        }
        OperationRow operation = qualityMapper.findOperation(order.id(), request.orderOperationId());
        if (operation == null) {
            throw ApiException.badRequest("订单工序不存在或不属于该订单");
        }
        LotOperationRow lotOperation = qualityMapper.findLotOperation(
                order.id(), lot.id(), operation.id());
        if (lotOperation == null) {
            throw ApiException.badRequest("批次与工序不匹配，不能建立外协单");
        }

        VendorView vendor = null;
        if (request.vendorId() != null) {
            vendor = outsourcingMapper.selectVendor(request.vendorId());
            if (vendor == null) {
                throw ApiException.badRequest("外协厂商不存在");
            }
            if (!vendor.active()) {
                throw ApiException.conflict("VENDOR_INACTIVE", "已停用厂商不能新建外协单");
            }
        }
        String vendorName = vendor != null ? vendor.name() : requiredVendorName(request.vendorName());
        BigDecimal cost = validateMoney(request.cost());
        LocalDateTime sentAt = request.sentAt();
        LocalDateTime expectedReturnAt = request.expectedReturnAt();
        if (expectedReturnAt == null && sentAt != null && vendor != null) {
            expectedReturnAt = plusLeadDays(sentAt, vendor.defaultLeadDays());
        }
        String outsourcingNo = trimToNull(request.outsourcingNo());
        if (outsourcingNo == null) {
            outsourcingNo = nextOutsourcingNo();
        } else if (outsourcingNo.length() > 64) {
            throw ApiException.badRequest("外协单号不能超过 64 个字符");
        }
        String status = sentAt == null ? "PLANNED" : "SENT";
        String note = trimToNull(request.note());

        outsourcingMapper.insertOrder(vendor == null ? null : vendor.id(), vendorName,
                order.id(), lot.id(), operation.id(), outsourcingNo, request.qty(), sentAt,
                expectedReturnAt, status, cost, note, user.id());
        long id = outsourcingMapper.lastInsertId();
        if (sentAt != null) {
            outsourcingMapper.insertEvent(id, "SENT", sentAt, request.qty(),
                    "创建外协单时登记发出", user.id());
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", order.id());
        detail.put("lotId", lot.id());
        detail.put("orderOperationId", operation.id());
        detail.put("lotOperationId", lotOperation.id());
        detail.put("outsourcingNo", outsourcingNo);
        detail.put("qty", request.qty());
        detail.put("status", status);
        detail.put("internalCapacityReserved", false);
        auditService.record("OUTSOURCING_ORDER_CREATED", "OUTSOURCING_ORDER", id, detail);
        return toView(outsourcingMapper.selectOrder(id));
    }

    public List<OrderView> orders(Long orderId, Long lotId, Long operationId, Long vendorId,
                                  String status, String productionNo, int limit) {
        if (orderId != null) {
            orderAccess.requireAccessibleOrder(orderId);
        }
        String normalizedStatus = trimToNull(status);
        if (normalizedStatus != null) {
            normalizedStatus = normalizedStatus.toUpperCase(Locale.ROOT);
            if (!ORDER_STATUSES.contains(normalizedStatus)) {
                throw ApiException.badRequest("外协状态不正确");
            }
        }
        List<OrderRow> rows = outsourcingMapper.searchOrders(orderId, lotId, operationId,
                vendorId, normalizedStatus, trimToNull(productionNo),
                Math.max(1, Math.min(limit, 500)));
        Set<Long> accessibleOrderIds = orderAccess.accessibleOrderIds(
                rows.stream().map(OrderRow::orderId).toList());
        return rows.stream()
                .filter(row -> accessibleOrderIds.contains(row.orderId()))
                .map(this::toView)
                .toList();
    }

    public OrderView get(long id) {
        OrderRow row = outsourcingMapper.selectOrder(id);
        if (row == null) {
            throw ApiException.notFound("外协单不存在");
        }
        orderAccess.requireAccessibleOrder(row.orderId());
        return toView(row);
    }

    @Transactional
    public OrderView send(long id, EventRequest request) {
        return recordEvent(id, "SENT", request);
    }

    @Transactional
    public OrderView doReturn(long id, EventRequest request) {
        return recordEvent(id, "RETURNED", request);
    }

    @Transactional
    public OrderView recordEvent(long id, String requestedType, EventRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        OrderRow order = outsourcingMapper.lockOrder(id);
        if (order == null) {
            throw ApiException.notFound("外协单不存在");
        }
        orderAccess.requireAccessibleOrder(order.orderId());
        String eventType = normalizeEventType(
                requestedType != null ? requestedType : request.eventType());
        LocalDateTime eventAt = request.eventAt() == null ? clock.now() : request.eventAt();
        Integer eventQty = request.qty();
        if (eventAt.isBefore(order.createdAt()) && "RETURNED".equals(eventType)) {
            throw ApiException.badRequest("返回时间不能早于外协单创建时间");
        }

        LocalDateTime sentAt = order.sentAt();
        LocalDateTime expectedAt = order.expectedReturnAt();
        LocalDateTime returnedAt = order.returnedAt();
        LocalDateTime acceptedAt = order.acceptedAt();
        String nextStatus;
        int storedQty;

        switch (eventType) {
            case "SENT" -> {
                if (!Set.of("PLANNED", "SENT", "PARTIALLY_RETURNED").contains(order.status())) {
                    throw ApiException.conflict("OUTSOURCING_STATUS_INVALID",
                            "只有待发出、已发出或部分返回的外协单可以继续登记发出");
                }
                int remaining = order.qty() - order.sentQty();
                if (remaining <= 0) {
                    throw ApiException.conflict("OUTSOURCING_QTY_EXCEEDED", "外协数量已全部发出");
                }
                storedQty = resolveEventQty(eventQty, remaining, "发出数量");
                sentAt = sentAt == null ? eventAt : sentAt;
                if (expectedAt == null && order.vendorId() != null) {
                    VendorView vendor = outsourcingMapper.selectVendor(order.vendorId());
                    if (vendor != null) {
                        expectedAt = plusLeadDays(sentAt, vendor.defaultLeadDays());
                    }
                }
                nextStatus = order.returnedQty() > 0 ? "PARTIALLY_RETURNED" : "SENT";
            }
            case "RETURNED" -> {
                if (!Set.of("SENT", "PARTIALLY_RETURNED").contains(order.status())) {
                    throw ApiException.conflict("OUTSOURCING_STATUS_INVALID",
                            "只有已发出且尚未全部返回的外协单可以登记返回");
                }
                int outstanding = order.sentQty() - order.returnedQty();
                if (outstanding <= 0) {
                    throw ApiException.conflict("OUTSOURCING_RETURN_WITHOUT_SENT",
                            "没有可登记返回的已发出数量");
                }
                if (sentAt != null && eventAt.isBefore(sentAt)) {
                    throw ApiException.badRequest("返回时间不能早于首次发出时间");
                }
                storedQty = resolveEventQty(eventQty, outstanding, "返回数量");
                int totalReturned = order.returnedQty() + storedQty;
                returnedAt = returnedAt == null ? eventAt : returnedAt;
                nextStatus = totalReturned >= order.qty() ? "RETURNED" : "PARTIALLY_RETURNED";
            }
            case "ACCEPTED" -> {
                if (!"RETURNED".equals(order.status())) {
                    throw ApiException.conflict("OUTSOURCING_STATUS_INVALID",
                            "只有已全部返回的外协单可以登记验收");
                }
                storedQty = eventQty == null ? order.returnedQty() : eventQty;
                if (storedQty <= 0 || storedQty != order.returnedQty()) {
                    throw ApiException.conflict("OUTSOURCING_ACCEPT_QTY_MISMATCH",
                            "当前外协验收按整单闭环，验收数量必须等于已返回数量 "
                                    + order.returnedQty() + " 件");
                }
                if (returnedAt != null && eventAt.isBefore(returnedAt)) {
                    throw ApiException.badRequest("验收时间不能早于首次返回时间");
                }
                returnGate.checkAcceptance(id);
                acceptedAt = eventAt;
                nextStatus = "ACCEPTED";
            }
            default -> throw ApiException.badRequest("外协事件必须是 SENT、RETURNED 或 ACCEPTED");
        }

        int updated = outsourcingMapper.updateProgress(id, order.status(), sentAt, expectedAt,
                returnedAt, acceptedAt, nextStatus);
        if (updated != 1) {
            throw ApiException.conflict("OUTSOURCING_STATUS_CHANGED",
                    "外协单状态已被其他操作更新，请刷新后重试");
        }
        if ("ACCEPTED".equals(nextStatus)) {
            applyAcceptedProgress(order, storedQty, eventAt);
        }
        outsourcingMapper.insertEvent(id, eventType, eventAt, storedQty,
                trimToNull(request.note()), user.id());
        auditService.record("OUTSOURCING_EVENT_RECORDED", "OUTSOURCING_ORDER", id,
                Map.of("orderId", order.orderId(), "eventType", eventType,
                        "qty", storedQty, "fromStatus", order.status(), "toStatus", nextStatus));
        return toView(outsourcingMapper.selectOrder(id));
    }

    @Transactional
    public OrderView updateCommercial(long id, CostRequest request) {
        orderAccess.requireUser();
        OrderRow order = outsourcingMapper.lockOrder(id);
        if (order == null) {
            throw ApiException.notFound("外协单不存在");
        }
        orderAccess.requireAccessibleOrder(order.orderId());
        BigDecimal cost = validateMoney(request.cost());
        outsourcingMapper.updateCommercial(id, cost, request.expectedReturnAt(),
                trimToNull(request.note()));
        auditService.record("OUTSOURCING_COMMERCIAL_UPDATED", "OUTSOURCING_ORDER", id,
                Map.of("orderId", order.orderId(), "cost", cost == null ? "" : cost));
        return toView(outsourcingMapper.selectOrder(id));
    }

    private void applyAcceptedProgress(OrderRow order, int acceptedQty, LocalDateTime acceptedAt) {
        LockedOperation operation = reportMapper.lockOperation(order.orderOperationId());
        if (operation == null || operation.orderId() != order.orderId()) {
            throw ApiException.conflict("OUTSOURCING_OPERATION_MISMATCH",
                    "外协单关联的订单工序不存在或归属不一致");
        }
        if ("CANCELLED".equals(operation.orderStatus()) || "COMPLETED".equals(operation.orderStatus())) {
            throw ApiException.conflict("ORDER_STATUS_INVALID",
                    "订单已取消或完成，不能回写外协验收进度");
        }
        LockedLotOperation lotOperation = reportMapper.lockLotOperation(
                operation.id(), order.lotId());
        if (lotOperation == null) {
            throw ApiException.conflict("OUTSOURCING_LOT_MISMATCH",
                    "外协单关联批次与订单工序不匹配");
        }
        if (lotOperation.completedQty() + acceptedQty > lotOperation.plannedQty()
                || operation.completedQty() + acceptedQty > operation.plannedQty()) {
            throw ApiException.conflict("OUTSOURCING_PROGRESS_EXCEEDED",
                    "验收数量超过工序剩余可报数量；可能已存在内部报工，请先核对批次进度");
        }

        int nextLotCompleted = lotOperation.completedQty() + acceptedQty;
        boolean lotCompleted = nextLotCompleted == lotOperation.plannedQty();
        reportMapper.updateLotProgress(lotOperation.id(), acceptedQty, 0,
                lotCompleted ? "COMPLETED" : "IN_PROGRESS", acceptedAt, null, null,
                order.sentAt() == null ? acceptedAt : order.sentAt());
        reportMapper.refreshLotSummary(lotOperation.lotId(),
                order.sentAt() == null ? acceptedAt : order.sentAt(), acceptedAt);

        int nextOperationCompleted = operation.completedQty() + acceptedQty;
        boolean operationCompleted = nextOperationCompleted == operation.plannedQty();
        reportMapper.updateProgress(operation.id(), acceptedQty, 0,
                operationCompleted ? "COMPLETED" : "IN_PROGRESS",
                operationCompleted ? acceptedAt : null, null, null, acceptedAt);
        String orderStatus = operationCompleted && operation.seqNo() == operation.lastSeqNo()
                ? "COMPLETED" : "IN_PROGRESS";
        reportMapper.updateOrderStatus(order.orderId(), orderStatus);
    }

    @Transactional
    public InspectionView createReturnInspection(long id, CreateInspectionRequest request) {
        orderAccess.requireUser();
        OrderRow order = outsourcingMapper.lockOrder(id);
        if (order == null) {
            throw ApiException.notFound("外协单不存在");
        }
        orderAccess.requireAccessibleOrder(order.orderId());
        if (order.returnedAt() == null && !Set.of("RETURNED", "PARTIALLY_RETURNED", "ACCEPTED")
                .contains(order.status())) {
            throw ApiException.conflict("OUTSOURCING_NOT_RETURNED",
                    "外协单尚未登记返回，不能创建回厂复检");
        }
        CreateInspectionRequest forced = new CreateInspectionRequest(
                order.orderId(), order.productionNo(), order.lotId(), order.orderOperationId(),
                QualityService.TYPE_OUTSOURCING_RETURN, request.result(), request.measuredValues(),
                request.defectReason(), request.disposition(), request.inspectorPersonCode(),
                request.inspectedAt(), request.note(), request.retentionUntil(), order.id(),
                request.drawingNo());
        InspectionView inspection = qualityService.createInspection(forced);
        auditService.record("OUTSOURCING_RETURN_INSPECTION_CREATED", "OUTSOURCING_ORDER", id,
                Map.of("orderId", order.orderId(), "inspectionId", inspection.id()));
        return inspection;
    }

    private OrderView toView(OrderRow row) {
        LocalDateTime now = clock.now();
        BigDecimal cycleDays = null;
        if (row.sentAt() != null && row.returnedAt() != null
                && !row.returnedAt().isBefore(row.sentAt())) {
            long minutes = Duration.between(row.sentAt(), row.returnedAt()).toMinutes();
            cycleDays = BigDecimal.valueOf(minutes)
                    .divide(BigDecimal.valueOf(1440), 2, RoundingMode.HALF_UP);
        }
        boolean closed = Set.of("RETURNED", "ACCEPTED", "CANCELLED").contains(row.status());
        boolean overdue = !closed && row.expectedReturnAt() != null
                && row.expectedReturnAt().isBefore(now);
        List<EventView> events = outsourcingMapper.selectEvents(row.id());
        return new OrderView(row.id(), row.vendorId(), row.vendorName(), row.orderId(),
                row.productionNo(), row.lotId(), row.lotNo(), row.orderOperationId(), row.seqNo(),
                row.operationName(), row.outsourcingNo(), row.qty(), row.sentAt(),
                row.expectedReturnAt(), row.returnedAt(), row.acceptedAt(), row.status(),
                row.cost(), row.note(), row.createdBy(), row.createdAt(), row.updatedAt(),
                row.sentQty(), row.returnedQty(), cycleDays, overdue,
                "NO_INTERNAL_EQUIPMENT_RESERVATION; USE_SCHEDULE_OUTSOURCING_OPERATION", events);
    }

    private static int resolveEventQty(Integer requested, int maximum, String label) {
        int value = requested == null ? maximum : requested;
        if (value <= 0) {
            throw ApiException.badRequest(label + "必须大于 0");
        }
        if (value > maximum) {
            throw ApiException.conflict("OUTSOURCING_QTY_EXCEEDED",
                    label + "不能超过当前可登记数量 " + maximum + " 件");
        }
        return value;
    }

    private static String normalizeEventType(String rawType) {
        String type = trimToNull(rawType);
        if (type == null) {
            throw ApiException.badRequest("外协事件类型不能为空");
        }
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "SEND", "SENT", "发出" -> "SENT";
            case "RETURN", "RETURNED", "RECEIVE", "RECEIVED", "返回", "回厂" -> "RETURNED";
            case "ACCEPT", "ACCEPTED", "验收" -> "ACCEPTED";
            default -> type.toUpperCase(Locale.ROOT);
        };
    }

    private static LocalDateTime plusLeadDays(LocalDateTime start, BigDecimal days) {
        long wholeDays = days.longValue();
        long minutes = days.remainder(BigDecimal.ONE)
                .multiply(BigDecimal.valueOf(1440)).setScale(0, RoundingMode.HALF_UP).longValue();
        return start.plusDays(wholeDays).plusMinutes(minutes);
    }

    private static BigDecimal validateLeadDays(BigDecimal value) {
        if (value.signum() < 0 || value.compareTo(new BigDecimal("3650")) > 0) {
            throw ApiException.badRequest("默认外协周期必须在 0—3650 天之间");
        }
        return value;
    }

    private static BigDecimal validateMoney(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0 || value.compareTo(MAX_MONEY) > 0) {
            throw ApiException.badRequest("外协费用必须在 0 到 9999999999.99 之间");
        }
        return value;
    }

    private static String requiredName(String value) {
        String name = trimToNull(value);
        if (name == null) {
            throw ApiException.badRequest("厂商名称不能为空");
        }
        if (name.length() > 128) {
            throw ApiException.badRequest("厂商名称不能超过 128 个字符");
        }
        return name;
    }

    private static String requiredVendorName(String value) {
        return requiredName(value);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nextOutsourcingNo() {
        return "OS-" + System.currentTimeMillis() + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }
}
