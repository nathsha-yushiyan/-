package com.machining.aps.master;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record RouteHoursRequest(
        @NotEmpty(message = "请至少提交一道工序")
        List<@Valid OperationHours> operations
) {
    public record OperationHours(
            @NotNull(message = "缺少工序序号")
            Integer seqNo,

            @NotNull(message = "请填写准备工时")
            @DecimalMin(value = "0", message = "准备工时不能小于 0")
            Double setupMinutes,

            @NotNull(message = "请填写单件工时")
            @DecimalMin(value = "0", message = "单件工时不能小于 0")
            Double unitMinutes,

            // 工艺指定机台（#22）：空串或 null 表示不指定；排产时作为硬约束且禁止拆分。
            @Size(max = 32, message = "指定机台编码过长")
            String designatedEquipmentCode
    ) {
        public OperationHours(Integer seqNo, Double setupMinutes, Double unitMinutes) {
            this(seqNo, setupMinutes, unitMinutes, null);
        }
    }
}
