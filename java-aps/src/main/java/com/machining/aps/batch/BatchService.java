package com.machining.aps.batch;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.auth.RbacService;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class BatchService {
    private final BatchMapper batchMapper;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final OrderDataScope orderDataScope;
    private final RbacService rbacService;

    public BatchService(BatchMapper batchMapper, BusinessClock clock, AuditService auditService,
                        OrderDataScope orderDataScope, RbacService rbacService) {
        this.batchMapper = batchMapper;
        this.clock = clock;
        this.auditService = auditService;
        this.orderDataScope = orderDataScope;
        this.rbacService = rbacService;
    }

    public List<BatchDtos.LotView> lots(long orderId) {
        orderDataScope.requireAccessibleOrder(orderId);
        return batchMapper.selectLots(orderId).stream().map(this::toLotView).toList();
    }

    @Transactional
    public BatchDtos.LotView split(long orderId, BatchDtos.SplitLotRequest request) {
        orderDataScope.requireAccessibleOrder(orderId);
        if (batchMapper.lockOrder(orderId) == null) {
            throw ApiException.notFound("订单不存在");
        }
        int operationCount = batchMapper.countOrderOperations(orderId);
        if (operationCount == 0) {
            throw ApiException.conflict("ORDER_WITHOUT_OPERATIONS", "订单没有工艺工序，不能创建批次");
        }
        int qty = request.qty();
        String lotNo = resolveLotNo(orderId, request.lotNo());
        if (request.sourceLotId() == null) {
            int orderQty = batchMapper.selectOrderQty(orderId);
            int allocated = batchMapper.sumLotQty(orderId);
            if (allocated + qty > orderQty) {
                throw ApiException.conflict("LOT_QTY_EXCEEDED",
                        "各批次数量合计不能超过订单数量；如需拆分已有批次请选择来源批次");
            }
        } else {
            BatchMapper.LotRow source = batchMapper.lockLot(request.sourceLotId());
            if (source == null || source.orderId() != orderId) {
                throw ApiException.badRequest("来源批次不存在或不属于当前订单");
            }
            if (qty >= source.qty()) {
                throw ApiException.badRequest("拆分数量必须小于来源批次数量；整批转移无需新建批次");
            }
            int remainingQty = source.qty() - qty;
            if (batchMapper.countCompletedAbove(source.id(), remainingQty) > 0) {
                throw ApiException.conflict("LOT_COMPLETED_QTY_CONFLICT",
                        "来源批次已有工序完成数量超过拆分后剩余数量，不能移出这么多数量");
            }
            batchMapper.reduceLotQty(source.id(), qty);
            batchMapper.reduceLotOperationQty(source.id(), qty);
        }

        batchMapper.insertLot(orderId, lotNo, qty);
        long lotId = batchMapper.lastInsertId();
        int inserted = batchMapper.insertLotOperations(lotId, orderId, qty);
        if (inserted != operationCount) {
            throw new IllegalStateException("Lot operation snapshot count mismatch");
        }
        auditService.record("LOT_CREATED", "PRODUCTION_LOT", lotId,
                Map.of("orderId", orderId, "lotNo", lotNo, "qty", qty,
                        "sourceLotId", request.sourceLotId() == null ? 0 : request.sourceLotId()));
        return toLotView(requireLot(lotId));
    }

    public List<BatchDtos.DeliveryView> deliveries(Long orderId) {
        AppUserDetails user = orderDataScope.requireUser();
        if (orderId != null) {
            orderDataScope.assertReportLineAccess(orderId);
        }
        OrderDataScope.LineFilter lines = orderDataScope.reportLineFilter(user);
        Long createdBy = "SELF".equals(user.dataScope()) || "LINE_SELF".equals(user.dataScope())
                ? user.id() : null;
        return batchMapper.selectDeliveries(orderId, lines.restricted(), lines.lineCodes(), createdBy);
    }

    @Transactional
    public BatchDtos.DeliveryView createDelivery(long orderId,
                                                  BatchDtos.CreateDeliveryRequest request) {
        orderDataScope.requireAccessibleOrder(orderId);
        if (batchMapper.lockOrder(orderId) == null) {
            throw ApiException.notFound("订单不存在");
        }
        Long lotId = request.lotId();
        if (lotId != null) {
            BatchMapper.LotRow lot = batchMapper.selectLot(lotId);
            if (lot == null || lot.orderId() != orderId) {
                throw ApiException.badRequest("交付批次不属于当前订单");
            }
        }
        int alreadyPlanned = batchMapper.sumDeliveryQty(orderId);
        int orderQty = batchMapper.selectOrderQty(orderId);
        if (alreadyPlanned + request.qty() > orderQty) {
            throw ApiException.conflict("DELIVERY_QTY_EXCEEDED",
                    "累计交付数量不能超过订单数量 " + orderQty + " 件");
        }
        String deliveryNo = nextDeliveryNo(orderId);
        batchMapper.insertDelivery(orderId, lotId, deliveryNo, request.qty(),
                request.plannedShipAt(), trimToNull(request.note()), CurrentUser.idOrNull());
        long id = batchMapper.lastInsertId();
        auditService.record("DELIVERY_CREATED", "DELIVERY_BATCH", id,
                Map.of("orderId", orderId, "deliveryNo", deliveryNo, "qty", request.qty()));
        return batchMapper.lockDelivery(id);
    }

    @Transactional
    public BatchDtos.DeliveryView ship(long id, BatchDtos.ShipRequest request) {
        BatchDtos.DeliveryView delivery = batchMapper.lockDelivery(id);
        if (delivery == null) {
            throw ApiException.notFound("交付批次不存在");
        }
        assertDeliveryAccessible(id);
        if (!"PLANNED".equals(delivery.status())) {
            throw ApiException.conflict("DELIVERY_STATUS_INVALID", "只有待发货批次可以登记发货");
        }
        LocalDateTime now = clock.now();
        LocalDateTime shippedAt = request.actualShipAt() == null ? now : request.actualShipAt();
        batchMapper.markShipped(id, shippedAt, trimToNull(request.note()));
        auditService.record("DELIVERY_SHIPPED", "DELIVERY_BATCH", id,
                Map.of("orderId", delivery.orderId(), "actualShipAt", shippedAt.toString()));
        return batchMapper.lockDelivery(id);
    }

    @Transactional
    public BatchDtos.DeliveryView receive(long id, BatchDtos.ReceiveRequest request) {
        BatchDtos.DeliveryView delivery = batchMapper.lockDelivery(id);
        if (delivery == null) {
            throw ApiException.notFound("交付批次不存在");
        }
        assertDeliveryAccessible(id);
        if (!"SHIPPED".equals(delivery.status())) {
            throw ApiException.conflict("DELIVERY_STATUS_INVALID", "只有已发货批次可以登记签收");
        }
        LocalDateTime receivedAt = request.receivedAt() == null ? clock.now() : request.receivedAt();
        batchMapper.markReceived(id, receivedAt, trimToNull(request.receiver()));
        auditService.record("DELIVERY_RECEIVED", "DELIVERY_BATCH", id,
                Map.of("orderId", delivery.orderId(), "receivedAt", receivedAt.toString()));
        return batchMapper.lockDelivery(id);
    }

    private BatchDtos.LotView toLotView(BatchMapper.LotRow row) {
        return new BatchDtos.LotView(row.id(), row.orderId(), row.productionNo(), row.lotNo(),
                row.qty(), row.completedQty(), row.scrapQty(), row.reworkQty(), row.status(),
                row.plannedStartAt(), row.actualStartAt(), row.actualEndAt(),
                batchMapper.selectLotOperations(row.id()));
    }

    private BatchMapper.LotRow requireLot(long id) {
        BatchMapper.LotRow row = batchMapper.selectLot(id);
        if (row == null) {
            throw ApiException.notFound("生产批次不存在");
        }
        return row;
    }

    private void assertDeliveryAccessible(long deliveryId) {
        BatchMapper.DeliveryAccessRow access = batchMapper.selectDeliveryAccess(deliveryId);
        if (access == null) {
            throw ApiException.notFound("交付批次不存在");
        }
        AppUserDetails user = orderDataScope.requireUser();
        String scope = user.dataScope();
        boolean lineAllowed = rbacService.canAccessLine(user, access.lineCode());
        boolean createdBySelf = access.createdBy() != null
                && access.createdBy() == user.id();
        boolean allowed = switch (scope) {
            case "ALL" -> true;
            case "LINE" -> lineAllowed;
            case "SELF" -> createdBySelf;
            case "LINE_SELF" -> lineAllowed && createdBySelf;
            default -> false;
        };
        if (!allowed) {
            throw ApiException.forbidden("DELIVERY_DATA_SCOPE_DENIED",
                    "当前账号的数据范围不允许操作该交付批次");
        }
    }

    private String resolveLotNo(long orderId, String requested) {
        String lotNo = trimToNull(requested);
        Set<String> existing = new HashSet<>(batchMapper.selectLotNos(orderId));
        if (lotNo != null) {
            if (existing.contains(lotNo)) {
                throw ApiException.conflict("LOT_NO_EXISTS", "批次号已存在");
            }
            return lotNo;
        }
        for (int index = 1; index < 10000; index++) {
            String candidate = String.format("L%02d", index);
            if (!existing.contains(candidate)) {
                return candidate;
            }
        }
        throw ApiException.conflict("LOT_NO_EXHAUSTED", "可用批次号已用尽");
    }

    private String nextDeliveryNo(long orderId) {
        Set<String> existing = new HashSet<>(batchMapper.selectDeliveryNos(orderId));
        for (int index = 1; index < 10000; index++) {
            String candidate = String.format("D%02d", index);
            if (!existing.contains(candidate)) {
                return candidate;
            }
        }
        throw ApiException.conflict("DELIVERY_NO_EXHAUSTED", "可用交付批号已用尽");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
