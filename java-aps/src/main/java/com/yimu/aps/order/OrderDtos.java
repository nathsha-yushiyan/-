package com.yimu.aps.order;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class OrderDtos {
    private OrderDtos() {
    }

    public record SummaryRow(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            int completedQty,
            LocalDateTime dueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            String lineName,
            boolean materialReady,
            boolean programReady,
            String status,
            int version,
            int operationCount,
            int completedOperationCount
    ) {
    }

    public record OperationView(
            long id,
            int seqNo,
            String operationName,
            String operationGroup,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            boolean locked,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode
    ) {
    }

    public record DetailView(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            int completedQty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            String lineName,
            boolean materialReady,
            boolean programReady,
            String status,
            int version,
            List<OperationView> operations
    ) {
    }

    public record CreateRequest(
            @NotBlank(message = "请填写客户订单号")
            @Size(max = 64, message = "客户订单号不能超过 64 个字符")
            String customerOrderNo,

            @Size(max = 64, message = "生产编号不能超过 64 个字符")
            String productionNo,

            @NotBlank(message = "请填写产品名称")
            @Size(max = 128, message = "产品名称不能超过 128 个字符")
            String productName,

            @Min(value = 1, message = "数量必须大于 0")
            int qty,

            @NotNull(message = "请选择交期")
            LocalDateTime dueAt,

            LocalDateTime readyAt,

            @NotBlank(message = "请选择工件尺寸")
            @Pattern(regexp = "small|medium|long", message = "工件尺寸不正确")
            String sizeCode,

            @NotBlank(message = "请选择工艺路线")
            @Size(max = 32, message = "工艺路线编码过长")
            String routeCode,

            Boolean materialReady,
            Boolean programReady
    ) {
    }

    public record UpdateRequest(
            @Min(value = 1, message = "数量必须大于 0")
            int qty,

            @NotNull(message = "请选择交期")
            LocalDateTime dueAt,

            @Min(value = 0, message = "订单版本不正确")
            int version
    ) {
    }
}
