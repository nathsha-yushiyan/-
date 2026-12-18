package com.machining.aps.quality;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.quality.QualityMapper.InspectionRow;
import com.machining.aps.quality.QualityMapper.LotOperationRow;
import com.machining.aps.quality.QualityMapper.LotRow;
import com.machining.aps.quality.QualityMapper.OperationRow;
import com.machining.aps.quality.QualityOrderAccess.OrderScope;
import com.machining.aps.quality.ReworkDtos.ConfirmRequest;
import com.machining.aps.quality.ReworkDtos.CreateRequest;
import com.machining.aps.quality.ReworkDtos.ReworkView;
import com.machining.aps.quality.ReworkDtos.StatusRequest;
import com.machining.aps.quality.ReworkMapper.ReworkRow;
import com.machining.aps.quality.ReworkMapper.SourceReportRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class ReworkService {
    private static final BigDecimal MAX_QUALITY_LOSS = new BigDecimal("9999999999.99");
    private static final Set<String> STATUSES =
            Set.of("SUGGESTED", "OPEN", "IN_PROGRESS", "CLOSED", "CANCELLED");

    private final ReworkMapper reworkMapper;
    private final QualityMapper qualityMapper;
    private final QualityOrderAccess orderAccess;
    private final BusinessClock clock;
    private final AuditService auditService;

    public ReworkService(ReworkMapper reworkMapper, QualityMapper qualityMapper,
                         QualityOrderAccess orderAccess, BusinessClock clock,
                         AuditService auditService) {
        this.reworkMapper = reworkMapper;
        this.qualityMapper = qualityMapper;
        this.orderAccess = orderAccess;
        this.clock = clock;
        this.auditService = auditService;
    }

    @Transactional
    public ReworkView create(CreateRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        OrderScope order = orderAccess.resolveAccessibleOrder(request.orderId(), request.productionNo());
        LotRow lot = qualityMapper.findLot(order.id(), request.lotId());
        if (lot == null) {
            throw ApiException.badRequest("批次不存在或不属于原销售订单");
        }
        OperationRow operation = qualityMapper.findOperation(order.id(), request.orderOperationId());
        if (operation == null) {
            throw ApiException.badRequest("原订单工序不存在或不属于该订单");
        }
        LotOperationRow lotOperation = qualityMapper.findLotOperation(
                order.id(), lot.id(), operation.id());
        if (lotOperation == null) {
            throw ApiException.badRequest("lot_operation 归属校验失败：批次与工序不匹配");
        }
        if (request.lotOperationId() != null
                && !Objects.equals(request.lotOperationId(), lotOperation.id())) {
            throw ApiException.conflict("LOT_OPERATION_MISMATCH",
                    "请求的 lotOperationId 与订单/批次/工序唯一关系不一致");
        }
        SourceReportRow sourceReport = null;
        if (request.sourceReportId() != null) {
            sourceReport = reworkMapper.findSourceReport(request.sourceReportId());
            if (sourceReport == null || sourceReport.orderOperationId() != operation.id()
                    || !Objects.equals(sourceReport.lotId(), lot.id())
                    || (sourceReport.lotOperationId() != null
                    && !Objects.equals(sourceReport.lotOperationId(), lotOperation.id()))) {
                throw ApiException.badRequest("原报工不存在，或不属于该订单、批次和工序");
            }
        }
        if (request.qualityInspectionId() != null) {
            InspectionRow inspection = qualityMapper.selectInspection(request.qualityInspectionId());
            if (inspection == null || inspection.orderId() != order.id()
                    || !Objects.equals(inspection.lotId(), lot.id())
                    || !Objects.equals(inspection.orderOperationId(), operation.id())) {
                throw ApiException.badRequest("质量检验记录不存在或与返工归属不匹配");
            }
            if (!"REWORK".equals(inspection.disposition())) {
                throw ApiException.conflict("REWORK_DISPOSITION_REQUIRED",
                        "依据检验登记返工时，该检验必须先由有 quality:disposition 权限的账号作出 REWORK 处置");
            }
            if (reworkMapper.selectActiveIdByInspection(request.qualityInspectionId()) != null) {
                throw ApiException.conflict("REWORK_SUGGESTION_EXISTS",
                        "该检验已生成返工建议，请由计划员在待确认返工列表中确认或驳回，不要重复登记");
            }
        }

        BigDecimal qualityLoss = request.qualityLoss() == null
                ? BigDecimal.ZERO : request.qualityLoss();
        validateNonNegativeMoney(qualityLoss, "质量损失");
        BigDecimal setupMinutes = request.setupMinutes() == null
                ? operation.setupMinutes() : request.setupMinutes();
        BigDecimal unitMinutes = request.unitMinutes() == null
                ? operation.unitMinutes() : request.unitMinutes();
        validateMinutes(setupMinutes, "准备工时");
        validateMinutes(unitMinutes, "单件工时");
        String routeCode = QualityOrderAccess.trimToNull(request.routeCode());
        if (routeCode == null) {
            routeCode = reworkMapper.selectOrderRouteCode(order.id());
        }
        if (routeCode != null && reworkMapper.countRoute(routeCode) == 0) {
            throw ApiException.badRequest("返工工艺路线不存在：" + routeCode);
        }
        String reason = QualityOrderAccess.trimToNull(request.reason());
        if (reason == null) {
            throw ApiException.badRequest("返工原因不能为空");
        }
        String requestKey = QualityOrderAccess.trimToNull(request.requestId());
        if (requestKey != null && requestKey.length() > 128) {
            throw ApiException.badRequest("幂等请求号不能超过 128 个字符");
        }
        if (requestKey != null) {
            ReworkRow previous = reworkMapper.selectByRequestKey(user.id(), requestKey);
            if (previous != null) {
                if (!sameRequest(previous, order.id(), lot.id(), operation.id(),
                        request.sourceReportId(), request.qty(), reason, qualityLoss,
                        routeCode, setupMinutes, unitMinutes)) {
                    throw ApiException.conflict("REWORK_REQUEST_KEY_CONFLICT",
                            "该幂等请求号已用于另一笔返工登记，请刷新或使用新的请求号");
                }
                return toView(previous);
            }
        }

        LotOperationRow lockedLotOperation = reworkMapper.lockLotOperation(lotOperation.id());
        if (lockedLotOperation == null) {
            throw new IllegalStateException("lot_operation disappeared: " + lotOperation.id());
        }
        if (request.qty() > lockedLotOperation.plannedQty()) {
            throw ApiException.conflict("REWORK_QTY_EXCEEDED",
                    "返工数量不能超过该批次工序计划数量 " + lockedLotOperation.plannedQty() + " 件");
        }
        if (sourceReport != null) {
            int reportQty = sourceReport.goodQty() + sourceReport.scrapQty();
            int alreadyRegistered = reworkMapper.sumActiveQtyBySourceReport(sourceReport.id());
            if (reportQty <= 0 || alreadyRegistered + request.qty() > reportQty) {
                throw ApiException.conflict("REWORK_QTY_EXCEEDED",
                        "同一原报工的有效返工数量不能超过其合格与报废合计 " + reportQty
                                + " 件；已登记 " + alreadyRegistered + " 件");
            }
        }

        reworkMapper.insertRework(order.id(), lot.id(), operation.id(),
                request.sourceReportId(), requestKey, request.qualityInspectionId(),
                order.productionNo(), reason, request.qty(),
                qualityLoss, routeCode, setupMinutes, unitMinutes, "OPEN", user.id());
        long reworkId = reworkMapper.lastInsertId();
        int updated = reworkMapper.incrementLotReworkQty(lotOperation.id(), request.qty());
        if (updated != 1) {
            throw new IllegalStateException("lot_operation rework quantity update did not affect one row");
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", order.id());
        detail.put("productionNo", order.productionNo());
        detail.put("lotId", lot.id());
        detail.put("orderOperationId", operation.id());
        detail.put("lotOperationId", lotOperation.id());
        detail.put("sourceReportId", request.sourceReportId());
        detail.put("qualityInspectionId", request.qualityInspectionId());
        detail.put("qty", request.qty());
        detail.put("qualityLoss", qualityLoss);
        detail.put("capacityTaskCreated", false);
        auditService.record("REWORK_CREATED", "REWORK_TASK", reworkId, detail);
        return toView(reworkMapper.selectRework(reworkId));
    }

    /**
     * Called by QualityService after a REWORK disposition. Creates a SUGGESTED rework task
     * that occupies no capacity until a planner confirms it. Silently skips inspections
     * without a lot/operation link (e.g. some IQC records) and is idempotent per inspection.
     */
    @Transactional
    public void suggestFromInspection(InspectionRow inspection, Long userId) {
        if (inspection.lotId() == null || inspection.orderOperationId() == null) {
            return;
        }
        if (reworkMapper.selectActiveIdByInspection(inspection.id()) != null) {
            return;
        }
        LotRow lot = qualityMapper.findLot(inspection.orderId(), inspection.lotId());
        OperationRow operation = qualityMapper.findOperation(
                inspection.orderId(), inspection.orderOperationId());
        LotOperationRow lotOperation = qualityMapper.findLotOperation(
                inspection.orderId(), inspection.lotId(), inspection.orderOperationId());
        if (lot == null || operation == null || lotOperation == null) {
            return;
        }
        String routeCode = reworkMapper.selectOrderRouteCode(inspection.orderId());
        String reason = "检验" + inspection.inspectionType() + "判定返工，待计划员确认";
        reworkMapper.insertRework(inspection.orderId(), lot.id(), operation.id(),
                null, null, inspection.id(), inspection.productionNo(), reason,
                lotOperation.plannedQty(), BigDecimal.ZERO, routeCode,
                operation.setupMinutes(), operation.unitMinutes(), "SUGGESTED", userId);
        long reworkId = reworkMapper.lastInsertId();

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", inspection.orderId());
        detail.put("productionNo", inspection.productionNo());
        detail.put("lotId", lot.id());
        detail.put("orderOperationId", operation.id());
        detail.put("lotOperationId", lotOperation.id());
        detail.put("qualityInspectionId", inspection.id());
        detail.put("qty", lotOperation.plannedQty());
        detail.put("capacityTaskCreated", false);
        auditService.record("REWORK_SUGGESTED", "REWORK_TASK", reworkId, detail);
    }

    @Transactional
    public ReworkView confirm(long id, ConfirmRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        if (!user.hasPermission("schedule:edit")) {
            throw ApiException.forbidden("SCHEDULE_EDIT_REQUIRED",
                    "只有具备排产权限的计划员可以确认返工建议并追加生产任务");
        }
        ReworkRow existing = reworkMapper.lockRework(id);
        if (existing == null) {
            throw ApiException.notFound("返工任务不存在");
        }
        orderAccess.requireAccessibleOrder(existing.orderId());
        String expected = QualityOrderAccess.trimToNull(request.expectedStatus());
        if (expected != null && !expected.equalsIgnoreCase(existing.status())) {
            throw ApiException.conflict("REWORK_STATUS_CHANGED",
                    "返工状态已被其他操作更新，请刷新后重试");
        }
        if (!"SUGGESTED".equals(existing.status())) {
            throw ApiException.conflict("REWORK_ALREADY_DECIDED",
                    "该返工建议已被确认或驳回，不能重复确认");
        }
        if (existing.lotOperationId() == null) {
            throw ApiException.conflict("REWORK_LOT_LINK_MISSING",
                    "返工建议缺少批次工序关联，无法追加任务");
        }
        LotOperationRow lockedLotOperation = reworkMapper.lockLotOperation(existing.lotOperationId());
        if (lockedLotOperation == null) {
            throw new IllegalStateException("lot_operation disappeared: " + existing.lotOperationId());
        }
        int qty = request.qty() == null ? existing.qty() : request.qty();
        if (qty > lockedLotOperation.plannedQty()) {
            throw ApiException.conflict("REWORK_QTY_EXCEEDED",
                    "返工数量不能超过该批次工序计划数量 " + lockedLotOperation.plannedQty() + " 件");
        }
        BigDecimal qualityLoss = request.qualityLoss() == null
                ? existing.qualityLoss() : request.qualityLoss();
        validateNonNegativeMoney(qualityLoss, "质量损失");
        BigDecimal setupMinutes = request.setupMinutes() == null
                ? existing.setupMinutes() : request.setupMinutes();
        BigDecimal unitMinutes = request.unitMinutes() == null
                ? existing.unitMinutes() : request.unitMinutes();
        validateMinutes(setupMinutes, "准备工时");
        validateMinutes(unitMinutes, "单件工时");
        String routeCode = QualityOrderAccess.trimToNull(request.routeCode());
        if (routeCode == null) {
            routeCode = existing.routeCode();
        }
        if (routeCode != null && reworkMapper.countRoute(routeCode) == 0) {
            throw ApiException.badRequest("返工工艺路线不存在：" + routeCode);
        }
        String reason = QualityOrderAccess.trimToNull(request.reason());
        if (reason == null) {
            reason = existing.reason();
        }

        int incremented = reworkMapper.incrementLotReworkQty(existing.lotOperationId(), qty);
        if (incremented != 1) {
            throw new IllegalStateException("lot_operation rework quantity update did not affect one row");
        }
        int confirmed = reworkMapper.confirmSuggestion(id, qty, qualityLoss, routeCode,
                setupMinutes, unitMinutes, reason, user.id(), clock.now());
        if (confirmed != 1) {
            throw ApiException.conflict("REWORK_STATUS_CHANGED",
                    "返工建议已被其他操作处理，请刷新后重试");
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", existing.orderId());
        detail.put("productionNo", existing.productionNo());
        detail.put("lotId", existing.lotId());
        detail.put("orderOperationId", existing.orderOperationId());
        detail.put("lotOperationId", existing.lotOperationId());
        detail.put("qualityInspectionId", existing.qualityInspectionId());
        detail.put("qty", qty);
        detail.put("qualityLoss", qualityLoss);
        detail.put("routeCode", routeCode);
        detail.put("capacityTaskCreated", true);
        auditService.record("REWORK_CONFIRMED", "REWORK_TASK", id, detail);
        return toView(reworkMapper.selectRework(id));
    }

    public List<ReworkView> listSuggestions(int limit) {
        return list(null, null, "SUGGESTED", null, limit);
    }

    @Transactional
    public ReworkView reject(long id, String expectedStatus) {
        AppUserDetails user = orderAccess.requireUser();
        if (!user.hasPermission("schedule:edit")) {
            throw ApiException.forbidden("SCHEDULE_EDIT_REQUIRED",
                    "只有具备排产权限的计划员可以驳回返工建议");
        }
        return updateStatus(id, new StatusRequest("CANCELLED", expectedStatus));
    }

    public List<ReworkView> list(Long orderId, Long lotId, String status,
                                 String productionNo, int limit) {
        if (orderId != null) {
            orderAccess.requireAccessibleOrder(orderId);
        }
        String normalizedStatus = QualityOrderAccess.trimToNull(status);
        if (normalizedStatus != null) {
            normalizedStatus = normalizedStatus.toUpperCase(java.util.Locale.ROOT);
            if (!STATUSES.contains(normalizedStatus)) {
                throw ApiException.badRequest("返工状态不正确");
            }
        }
        List<ReworkRow> rows = reworkMapper.searchRework(orderId, lotId, normalizedStatus,
                QualityOrderAccess.trimToNull(productionNo),
                Math.max(1, Math.min(limit, 500)));
        Set<Long> accessibleOrderIds = orderAccess.accessibleOrderIds(
                rows.stream().map(ReworkRow::orderId).toList());
        return rows.stream()
                .filter(row -> accessibleOrderIds.contains(row.orderId()))
                .map(ReworkService::toView)
                .toList();
    }

    public ReworkView get(long id) {
        ReworkRow row = reworkMapper.selectRework(id);
        if (row == null) {
            throw ApiException.notFound("返工任务不存在");
        }
        orderAccess.requireAccessibleOrder(row.orderId());
        return toView(row);
    }

    @Transactional
    public ReworkView updateStatus(long id, StatusRequest request) {
        String nextStatus = request.status().trim().toUpperCase(java.util.Locale.ROOT);
        if (!STATUSES.contains(nextStatus)) {
            throw ApiException.badRequest(
                    "返工状态必须是 SUGGESTED、OPEN、IN_PROGRESS、CLOSED 或 CANCELLED");
        }
        ReworkRow existing = reworkMapper.lockRework(id);
        if (existing == null) {
            throw ApiException.notFound("返工任务不存在");
        }
        orderAccess.requireAccessibleOrder(existing.orderId());
        String expected = QualityOrderAccess.trimToNull(request.expectedStatus());
        if (expected != null && !expected.equalsIgnoreCase(existing.status())) {
            throw ApiException.conflict("REWORK_STATUS_CHANGED",
                    "返工状态已被其他操作更新，请刷新后重试");
        }
        if (!canTransition(existing.status(), nextStatus)) {
            throw ApiException.conflict("REWORK_STATUS_INVALID",
                    "不允许从 " + existing.status() + " 变更为 " + nextStatus);
        }
        if ("CANCELLED".equals(nextStatus) && !"SUGGESTED".equals(existing.status())) {
            if (existing.lotOperationId() == null) {
                throw ApiException.conflict("REWORK_LOT_LINK_MISSING",
                        "返工记录缺少批次工序关联，不能自动回冲返工数量");
            }
            int reversed = reworkMapper.decrementLotReworkQty(
                    existing.lotOperationId(), existing.qty());
            if (reversed != 1) {
                throw ApiException.conflict("REWORK_QTY_REVERSAL_FAILED",
                        "批次返工累计数量不足，无法取消并回冲；请先核对批次进度");
            }
        }
        int updated = reworkMapper.updateStatus(id, existing.status(), nextStatus, clock.now());
        if (updated != 1) {
            throw ApiException.conflict("REWORK_STATUS_CHANGED", "返工状态并发更新失败，请刷新后重试");
        }
        auditService.record("REWORK_STATUS_UPDATED", "REWORK_TASK", id,
                Map.of("orderId", existing.orderId(), "fromStatus", existing.status(),
                        "toStatus", nextStatus));
        return toView(reworkMapper.selectRework(id));
    }

    @Transactional
    public ReworkView close(long id, String expectedStatus) {
        return updateStatus(id, new StatusRequest("CLOSED", expectedStatus));
    }

    private static boolean canTransition(String current, String next) {
        if ("SUGGESTED".equals(current)) {
            // 确认走专门的 confirm 接口（同时追加产能需求），状态接口只允许计划员驳回建议
            return "CANCELLED".equals(next);
        }
        if ("OPEN".equals(current)) {
            return Set.of("IN_PROGRESS", "CLOSED", "CANCELLED").contains(next);
        }
        if ("IN_PROGRESS".equals(current)) {
            return Set.of("CLOSED", "CANCELLED").contains(next);
        }
        return false;
    }

    private static boolean sameRequest(ReworkRow previous, long orderId, long lotId,
                                       long operationId, Long sourceReportId, int qty,
                                       String reason, BigDecimal qualityLoss, String routeCode,
                                       BigDecimal setupMinutes, BigDecimal unitMinutes) {
        return previous.orderId() == orderId
                && Objects.equals(previous.lotId(), lotId)
                && previous.orderOperationId() == operationId
                && Objects.equals(previous.sourceReportId(), sourceReportId)
                && previous.qty() == qty
                && Objects.equals(previous.reason(), reason)
                && previous.qualityLoss().compareTo(qualityLoss) == 0
                && Objects.equals(previous.routeCode(), routeCode)
                && previous.setupMinutes().compareTo(setupMinutes) == 0
                && previous.unitMinutes().compareTo(unitMinutes) == 0;
    }

    private static void validateNonNegativeMoney(BigDecimal value, String label) {
        if (value.signum() < 0 || value.compareTo(MAX_QUALITY_LOSS) > 0) {
            throw ApiException.badRequest(label + "必须在 0 到 9999999999.99 之间");
        }
    }

    private static void validateMinutes(BigDecimal value, String label) {
        if (value == null || value.signum() < 0 || value.compareTo(new BigDecimal("99999999.99")) > 0) {
            throw ApiException.badRequest(label + "必须是非负数且不能超过 99999999.99");
        }
    }

    private static ReworkView toView(ReworkRow row) {
        String schedulingStatus;
        boolean capacityTaskCreated;
        switch (row.status()) {
            case "SUGGESTED" -> {
                capacityTaskCreated = false;
                schedulingStatus = "PENDING_PLANNER_CONFIRMATION";
            }
            case "OPEN", "IN_PROGRESS" -> {
                capacityTaskCreated = true;
                schedulingStatus = "DEMAND_INCLUDED";
            }
            case "CLOSED" -> {
                capacityTaskCreated = false;
                schedulingStatus = "CLOSED";
            }
            default -> {
                capacityTaskCreated = false;
                schedulingStatus = "CANCELLED";
            }
        }
        return new ReworkView(row.id(), row.orderId(), row.productionNo(), row.lotId(),
                row.lotNo(), row.orderOperationId(), row.lotOperationId(), row.sourceReportId(),
                row.qualityInspectionId(), row.reason(), row.qty(), row.qualityLoss(),
                row.routeCode(), row.setupMinutes(), row.unitMinutes(), row.status(),
                row.createdBy(), row.createdAt(), row.closedAt(),
                row.confirmedBy(), row.confirmedAt(),
                capacityTaskCreated, schedulingStatus);
    }
}
