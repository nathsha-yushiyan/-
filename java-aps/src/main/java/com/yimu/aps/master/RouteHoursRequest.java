package com.yimu.aps.master;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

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
            Double unitMinutes
    ) {
    }
}
