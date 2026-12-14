package com.yimu.aps.order;

import com.yimu.aps.common.ApiException;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.Set;

public record OrderQuery(
        String keyword,
        String status,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime dueFrom,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime dueTo,
        Integer page,
        Integer size
) {
    private static final Set<String> STATUSES = Set.of(
            "OPEN", "IN_PROGRESS", "COMPLETED", "CANCELLED");

    public OrderQuery {
        keyword = trimToNull(keyword);
        status = trimToNull(status);
        if (status != null) {
            status = status.toUpperCase();
            if (!STATUSES.contains(status)) {
                throw ApiException.badRequest("订单状态不正确");
            }
        }
        page = page == null || page < 1 ? 1 : page;
        size = size == null || size < 1 ? 20 : Math.min(size, 100);
        if (dueFrom != null && dueTo != null && !dueFrom.isBefore(dueTo)) {
            throw ApiException.badRequest("交期结束时间必须晚于开始时间");
        }
    }

    public int offset() {
        return (page - 1) * size;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
