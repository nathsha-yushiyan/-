package com.yimu.aps.master;

import java.util.List;

public record RouteTemplate(
        String code,
        String lineCode,
        String productName,
        String label,
        List<OperationTemplate> operations
) {
    public record OperationTemplate(
            int seq,
            String name,
            String group,
            double setupMinutes,
            double unitMinutes
    ) {
    }
}
