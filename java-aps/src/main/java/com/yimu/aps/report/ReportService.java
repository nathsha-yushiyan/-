package com.yimu.aps.report;

import com.yimu.aps.audit.AuditService;
import com.yimu.aps.auth.AppUserDetails;
import com.yimu.aps.auth.CurrentUser;
import com.yimu.aps.common.ApiException;
import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.report.ReportDtos.OperationView;
import com.yimu.aps.report.ReportDtos.SubmitRequest;
import com.yimu.aps.report.ReportDtos.SubmitResult;
import com.yimu.aps.report.ReportDtos.ReportView;
import com.yimu.aps.report.ReportMapper.ExistingReport;
import com.yimu.aps.report.ReportPersistence.LockedOperation;
import com.yimu.aps.report.ReportPersistence.ReportRow;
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

    public ReportService(ReportMapper reportMapper, BusinessClock clock, AuditService auditService) {
        this.reportMapper = reportMapper;
        this.clock = clock;
        this.auditService = auditService;
    }

    @Transactional
    public SubmitResult submit(SubmitRequest request) {
        AppUserDetails user = requireUser();
        String idempotencyKey = request.idempotencyKey().trim();
        LockedOperation operation = reportMapper.lockOperation(request.operationId());
        if (operation == null) {
            throw ApiException.notFound("工序不存在");
        }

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
        int goodQty = request.goodQty();
        int scrapQty = request.scrapQty();
        if (goodQty == 0 && scrapQty == 0) {
            throw ApiException.badRequest("合格数和不合格数至少填写一项大于 0");
        }
        int remaining = operation.plannedQty() - operation.completedQty();
        if (goodQty > remaining) {
            throw ApiException.conflict("REPORT_QTY_EXCEEDED",
                    "本次合格数不能超过剩余可报数量 " + remaining + " 件");
        }
        if ("COMPLETED".equals(operation.status()) && (goodQty > 0 || scrapQty > 0)) {
            throw ApiException.conflict("OPERATION_COMPLETED", "该工序已完成，不能重复增加进度");
        }

        String equipmentCode = trimToNull(request.equipmentCode());
        if (equipmentCode == null || reportMapper.activeEquipment(equipmentCode) == 0) {
            throw ApiException.badRequest("请选择有效设备");
        }
        String personCode = resolvePersonCode(request, user);
        if (reportMapper.qualified(personCode, equipmentCode) == 0) {
            throw ApiException.badRequest("所选人员不具备该设备的操作资格，请先在产能人员中核对");
        }

        LocalDateTime now = clock.now();
        int nextCompleted = operation.completedQty() + goodQty;
        boolean operationCompleted = nextCompleted == operation.plannedQty();
        String operationStatus = operationCompleted ? "COMPLETED" : "IN_PROGRESS";
        LocalDateTime actualEnd = operationCompleted ? now : null;

        reportMapper.insertReport(operation.id(), goodQty, scrapQty, request.actualMinutes(),
                equipmentCode, personCode, user.id(), idempotencyKey, now);
        long reportId = reportMapper.lastInsertId();
        reportMapper.updateProgress(operation.id(), goodQty, scrapQty, operationStatus,
                actualEnd, equipmentCode, personCode, now);

        String orderStatus = operationCompleted && operation.seqNo() == operation.lastSeqNo()
                ? "COMPLETED" : "IN_PROGRESS";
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
        return duplicate(existing, request, user);
    }

    @Transactional(readOnly = true)
    public List<OperationView> operations(Long orderId, String keyword,
                                          boolean includeCompleted, int limit) {
        String normalizedKeyword = trimToNull(keyword);
        return reportMapper.selectOperations(orderId, normalizedKeyword, includeCompleted,
                Math.max(1, Math.min(limit, 500)));
    }

    @Transactional(readOnly = true)
    public List<ReportView> reports(Long orderId, int limit) {
        return reportMapper.selectReports(orderId, Math.max(1, Math.min(limit, 500)))
                .stream().map(ReportService::toView).toList();
    }

    private SubmitResult duplicate(ExistingReport existing, SubmitRequest request,
                                    AppUserDetails user) {
        if (!Long.valueOf(user.id()).equals(existing.reporterUserId())) {
            throw ApiException.forbidden("IDEMPOTENCY_KEY_OTHER_USER",
                    "该提交编号已被其他账号使用，请刷新页面后重新生成");
        }
        if (existing.operationId() != request.operationId()
                || existing.goodQty() != request.goodQty()
                || existing.scrapQty() != request.scrapQty()
                || !sameNumber(existing.actualMinutes(), request.actualMinutes())
                || !sameText(existing.equipmentCode(), request.equipmentCode())
                || !sameText(existing.personCode(), normalizedRequestedPerson(request, user))) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSE",
                    "该提交编号已用于另一笔报工，请刷新页面后重新提交");
        }
        return new SubmitResult(toView(reportMapper.selectReport(existing.id())), true);
    }

    private String resolvePersonCode(SubmitRequest request, AppUserDetails user) {
        if ("OPERATOR".equals(user.role())) {
            if (user.personCode() == null || user.personCode().isBlank()) {
                throw ApiException.conflict("ACCOUNT_PERSON_MISSING",
                        "当前操作员账号尚未关联人员档案，请联系管理员");
            }
            return user.personCode();
        }
        String personCode = trimToNull(request.personCode());
        if (personCode == null) {
            throw ApiException.badRequest("请选择实际操作人员");
        }
        return personCode;
    }

    private static String normalizedRequestedPerson(SubmitRequest request, AppUserDetails user) {
        return "OPERATOR".equals(user.role()) ? user.personCode() : trimToNull(request.personCode());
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
                row.reportedAt());
    }
}
