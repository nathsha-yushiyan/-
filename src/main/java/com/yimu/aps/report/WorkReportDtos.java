package com.yimu.aps.report;

import java.time.LocalDateTime;
import java.util.List;

/** JSON models for lightweight shop-floor reporting. */
public final class WorkReportDtos {
    private WorkReportDtos() {
    }

    public record OperationOption(
            long orderOperationId,
            String orderKey,
            int seqNo,
            String operationName,
            String status,
            int plannedQty,
            int completedQty
    ) {
    }

    public record ReportRequest(
            Long orderOperationId,
            Integer goodQty,
            Integer scrapQty,
            Double actualMinutes,
            String equipmentCode,
            String personCode
    ) {
    }

    public record RecentReport(
            long id,
            String orderKey,
            int seqNo,
            String operationName,
            int goodQty,
            int scrapQty,
            Double actualMinutes,
            String equipmentCode,
            String personCode,
            LocalDateTime reportedAt
    ) {
    }

    public record ReportResult(boolean success, long reportId, int completedQty, String status) {
    }

    public record OperationList(List<OperationOption> operations) {
    }

    public record RecentList(List<RecentReport> reports) {
    }
}
