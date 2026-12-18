package com.machining.aps.master;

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
            String designatedEquipmentCode,
            double setupMinutes,
            double unitMinutes
    ) {
        public OperationTemplate(int seq, String name, String group,
                                 double setupMinutes, double unitMinutes) {
            this(seq, name, group, null, setupMinutes, unitMinutes);
        }
    }
}
