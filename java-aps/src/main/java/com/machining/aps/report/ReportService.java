package com.machining.aps.report;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.quality.FirstArticleGate;
import com.machining.aps.report.ReportDtos.EquipmentOption;
import com.machining.aps.report.ReportDtos.LotOption;
import com.machining.aps.report.ReportDtos.OperationView;
import com.machining.aps.report.ReportDtos.SubmitRequest;
import com.machining.aps.report.ReportDtos.SubmitResult;
import com.machining.aps.report.ReportDtos.ReportView;
import com.machining.aps.report.ReportMapper.ExistingReport;
import com.machining.aps.report.ReportPersistence.LockedLotOperation;
import com.machining.aps.report.ReportPersistence.LockedOperation;
import com.machining.aps.report.ReportPersistence.ReportRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
public class ReportService {
    private final ReportMapper reportMapper;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final FirstArticleGate firstArticleGate;
    private final OrderDataScope orderDataScope;

    public ReportService(ReportMapper reportMapper, BusinessClock clock, AuditService auditService,
                         FirstArticleGate firstArticleGate, OrderDataScope orderDataScope) {
        this.reportMapper = reportMapper;
        this.clock = clock;
        this.auditService = auditService;
        this.firstArticleGate = firstArticleGate;
        this.orderDataScope = orderDataScope;
    }

    @Transactional
    public SubmitResult submit(SubmitRequest request) {
        AppUserDetails user = requireUser();
        String idempotencyKey = request.idempotencyKey().trim();
        LockedOperation operation = reportMapper.lockOperation(request.operationId());
        if (operation == null) {
            throw ApiException.notFound("工序不存在");
        }
        orderDataScope.assertReportLineAccess(operation.orderId());
        String personCode = resolvePersonCode(request.personCode(), user);

        ExistingReport existing = reportMapper.findIdempotency(idempotencyKey);
        if (existing != null) {
            return duplicate(existing, request, user);
        }

        if ("CANCELLED".equals(operation.orderStatus())) {
            throw ApiException.conflict("ORDER_CANCELLED", "订单已取消，不能继续报工");
        }
        if ("COMPLETED".equals(operation.orderStatus())) {
            throw ApiException.conflict("ORDER_COMPLETED", "订单已完成，不能继续报工");
        }
        if ("OUTSOURCING".equals(operation.executionMode())) {
            throw ApiException.conflict("OUTSOURCING_OPERATION",
                    "该工序为外协工序，不能在内部设备上重复报工；请登记外协发出、返回和验收");
        }
        LockedLotOperation lotOperation = reportMapper.lockLotOperation(
                operation.id(), request.lotId());
        if (lotOperation == null) {
            throw ApiException.badRequest("生产批次不存在或不属于该工序");
        }
        int goodQty = request.goodQty();
        int scrapQty = request.scrapQty();
        if (goodQty == 0 && scrapQty == 0) {
            throw ApiException.badRequest("合格数和不合格数至少填写一项大于 0");
        }
        int remaining = lotOperation.plannedQty() - lotOperation.completedQty();
        if (goodQty > remaining) {
            throw ApiException.conflict("REPORT_QTY_EXCEEDED",
                    "本次合格数不能超过该批次剩余可报数量 " + remaining + " 件");
        }
        if ("COMPLETED".equals(lotOperation.status()) && (goodQty > 0 || scrapQty > 0)) {
            throw ApiException.conflict("OPERATION_COMPLETED", "该批次工序已完成，不能重复增加进度");
        }
        firstArticleGate.checkGoodReport(operation.id(), lotOperation.lotId(),
                operation.firstArticleRequired(), goodQty);

        String equipmentCode = trimToNull(request.equipmentCode());
        if (equipmentCode == null || reportMapper.activeEquipment(equipmentCode) == 0) {
            throw ApiException.badRequest("请选择有效设备");
        }
        if (reportMapper.activePerson(personCode) == 0) {
            throw ApiException.badRequest("实际操作人员不存在或已停用，请先在产能人员中核对");
        }
        if (reportMapper.countUsableEquipment(operation.id(), personCode, equipmentCode) == 0) {
            if ("OPERATOR".equals(user.role())) {
                throw ApiException.forbidden("EQUIPMENT_NOT_IN_TASK_POOL",
                        "该设备不在你对这道工序的可报工范围内，请选择本人有资格且与工序兼容的设备");
            }
            throw ApiException.badRequest(
                    "所选设备不适用于该工序，或实际操作人员不具备该设备的有效操作资格");
        }

        LocalDateTime now = clock.now();
        LocalDateTime startedAt = request.startedAt() == null ? now : request.startedAt();
        LocalDateTime endedAt = request.endedAt();
        if (endedAt != null && endedAt.isBefore(startedAt)) {
            throw ApiException.badRequest("结束时间不能早于开始时间");
        }
        int nextLotCompleted = lotOperation.completedQty() + goodQty;
        boolean lotCompleted = nextLotCompleted == lotOperation.plannedQty();
        String lotOperationStatus = lotCompleted ? "COMPLETED" : "IN_PROGRESS";
        LocalDateTime lotActualEnd = lotCompleted ? (endedAt == null ? now : endedAt) : null;

        int nextOrderCompleted = operation.completedQty() + goodQty;
        boolean orderOperationCompleted = nextOrderCompleted == operation.plannedQty();
        String orderOperationStatus = orderOperationCompleted ? "COMPLETED" : "IN_PROGRESS";
        LocalDateTime orderActualEnd = orderOperationCompleted ? now : null;

        reportMapper.insertReport(operation.id(), lotOperation.lotId(), lotOperation.id(),
                goodQty, scrapQty, trimToNull(request.defectReason()), request.actualMinutes(),
                equipmentCode, personCode, user.id(), idempotencyKey, now, startedAt, endedAt);
        long reportId = reportMapper.lastInsertId();
        reportMapper.updateLotProgress(lotOperation.id(), goodQty, scrapQty, lotOperationStatus,
                lotActualEnd, equipmentCode, personCode, startedAt);
        reportMapper.refreshLotSummary(lotOperation.lotId(), startedAt, now);
        reportMapper.updateProgress(operation.id(), goodQty, scrapQty, orderOperationStatus,
                orderActualEnd, equipmentCode, personCode, now);

        String orderStatus = orderOperationCompleted
                && operation.seqNo() == operation.lastSeqNo() ? "COMPLETED" : "IN_PROGRESS";
        reportMapper.updateOrderStatus(operation.orderId(), orderStatus);

        auditService.record("WORK_REPORTED", "WORK_REPORT", reportId, Map.of(
                "orderId", operation.orderId(),
                "operationId", operation.id(),
                "goodQty", goodQty,
                "scrapQty", scrapQty,
                "orderStatus", orderStatus));
        return new SubmitResult(toView(reportMapper.selectReport(reportId)), false);
    }

    @Transactional(readOnly = true)
    public SubmitResult findDuplicate(SubmitRequest request) {
        AppUserDetails user = requireUser();
        ExistingReport existing = reportMapper.findIdempotency(request.idempotencyKey().trim());
        if (existing == null) {
            throw ApiException.conflict("IDEMPOTENCY_CONFLICT",
                    "报工请求发生唯一键冲突，但无法读取原记录，请刷新报工流水核对");
        }
        assertOperationLineAccess(existing.operationId());
        return duplicate(existing, request, user);
    }

    @Transactional(readOnly = true)
    public List<OperationView> operations(Long orderId, String keyword,
                                          boolean includeCompleted, int limit) {
        AppUserDetails user = requireUser();
        String personCode = ownPersonCodeOrNull(user);
        OrderDataScope.LineFilter lines = orderDataScope.reportLineFilter(user);
        boolean effectiveIncludeCompleted = personCode == null && includeCompleted;
        String normalizedKeyword = trimToNull(keyword);
        return reportMapper.selectOperations(orderId, normalizedKeyword, effectiveIncludeCompleted,
                personCode, lines.restricted(), lines.lineCodes(),
                Math.max(1, Math.min(limit, 500)));
    }

    @Transactional(readOnly = true)
    public List<ReportView> reports(Long orderId, int limit) {
        AppUserDetails user = requireUser();
        String personCode = ownPersonCodeOrNull(user);
        OrderDataScope.LineFilter lines = orderDataScope.reportLineFilter(user);
        return reportMapper.selectReports(orderId, personCode, lines.restricted(), lines.lineCodes(),
                        Math.max(1, Math.min(limit, 500)))
                .stream().map(ReportService::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<LotOption> lots(long operationId) {
        AppUserDetails user = requireUser();
        assertOperationLineAccess(operationId);
        if (orderDataScope.selfOnlyReports(user)) {
            String personCode = requireActiveOperatorPerson(user);
            if (reportMapper.countTaskPoolOperation(operationId, personCode) == 0) {
                throw ApiException.forbidden("OPERATION_NOT_IN_TASK_POOL",
                        "该工序不在当前账号绑定人员的可报工任务范围内");
            }
        }
        return reportMapper.selectLotOptions(operationId);
    }

    @Transactional(readOnly = true)
    public List<EquipmentOption> equipment(long operationId, String requestedPersonCode) {
        AppUserDetails user = requireUser();
        assertOperationLineAccess(operationId);
        String personCode = resolvePersonCode(requestedPersonCode, user);
        if (reportMapper.activePerson(personCode) == 0) {
            throw ApiException.badRequest("实际操作人员不存在或已停用，请先在产能人员中核对");
        }
        return reportMapper.selectCompatibleEquipment(operationId, personCode);
    }

    private void assertOperationLineAccess(long operationId) {
        Long orderId = reportMapper.selectOrderId(operationId);
        if (orderId == null) {
            throw ApiException.notFound("工序不存在");
        }
        orderDataScope.assertReportLineAccess(orderId);
    }

    private SubmitResult duplicate(ExistingReport existing, SubmitRequest request,
                                    AppUserDetails user) {
        if (!Long.valueOf(user.id()).equals(existing.reporterUserId())) {
            throw ApiException.forbidden("IDEMPOTENCY_KEY_OTHER_USER",
                    "该提交编号已被其他账号使用，请刷新页面后重新生成");
        }
        if (existing.operationId() != request.operationId()
                || (request.lotId() != null && !request.lotId().equals(existing.lotId()))
                || existing.goodQty() != request.goodQty()
                || existing.scrapQty() != request.scrapQty()
                || !sameNumber(existing.actualMinutes(), request.actualMinutes())
                || !sameText(existing.equipmentCode(), request.equipmentCode())
                || !sameText(existing.personCode(), normalizedRequestedPerson(request, user))
                || (request.startedAt() != null
                    && !sameDateTime(existing.startedAt(), request.startedAt()))
                || !sameDateTime(existing.endedAt(), request.endedAt())
                || !sameText(existing.defectReason(), trimToNull(request.defectReason()))) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSE",
                    "该提交编号已用于另一笔报工，请刷新页面后重新提交");
        }
        return new SubmitResult(toView(reportMapper.selectReport(existing.id())), true);
    }

    private String resolvePersonCode(String requestedPersonCode, AppUserDetails user) {
        if (orderDataScope.selfOnlyReports(user)) {
            return requireActiveOperatorPerson(user);
        }
        String personCode = trimToNull(requestedPersonCode);
        if (personCode == null) {
            throw ApiException.badRequest("请选择实际操作人员");
        }
        return personCode;
    }

    private String ownPersonCodeOrNull(AppUserDetails user) {
        return orderDataScope.selfOnlyReports(user) ? requireActiveOperatorPerson(user) : null;
    }

    private String requireActiveOperatorPerson(AppUserDetails user) {
        String personCode = trimToNull(user.personCode());
        if (personCode == null) {
            throw ApiException.conflict("ACCOUNT_PERSON_MISSING",
                    "当前操作员账号尚未关联人员档案，请联系管理员");
        }
        if (reportMapper.activePerson(personCode) == 0) {
            throw ApiException.conflict("ACCOUNT_PERSON_UNAVAILABLE",
                    "当前操作员绑定的人员档案不存在或已停用，请联系管理员");
        }
        return personCode;
    }

    private String normalizedRequestedPerson(SubmitRequest request, AppUserDetails user) {
        return orderDataScope.selfOnlyReports(user)
                ? user.personCode() : trimToNull(request.personCode());
    }

    private static boolean sameNumber(java.math.BigDecimal left, java.math.BigDecimal right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.compareTo(right) == 0;
    }

    private static boolean sameText(String left, String right) {
        return java.util.Objects.equals(left, right);
    }

    private static boolean sameDateTime(LocalDateTime left, LocalDateTime right) {
        return java.util.Objects.equals(left, right);
    }

    private static AppUserDetails requireUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ReportView toView(ReportRow row) {
        return new ReportView(row.id(), row.operationId(), row.orderId(), row.productionNo(),
                row.customerOrderNo(), row.seqNo(), row.operationName(), row.goodQty(),
                row.scrapQty(), row.actualMinutes(), row.equipmentCode(), row.equipmentName(),
                row.personCode(), row.personName(), row.reporterUserId(), row.reporterName(),
                row.reportedAt(), row.lotId(), row.lotNo(), row.startedAt(), row.endedAt(),
                row.defectReason());
    }
}
