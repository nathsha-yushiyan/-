package com.yimu.aps.report;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class ReportPersistence {
    private ReportPersistence() {
    }

    public record LockedOperation(
            long id,
            long orderId,
            int seqNo,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            String orderStatus,
            int lastSeqNo
    ) {
    }

    public record ReportRow(
            long id,
            long operationId,
            long orderId,
            String productionNo,
            String customerOrderNo,
            int seqNo,
            String operationName,
            int goodQty,
            int scrapQty,
            BigDecimal actualMinutes,
            String equipmentCode,
            String equipmentName,
            String personCode,
            String personName,
            Long reporterUserId,
            String reporterName,
            LocalDateTime reportedAt,
            String idempotencyKey
    ) {
    }
}
