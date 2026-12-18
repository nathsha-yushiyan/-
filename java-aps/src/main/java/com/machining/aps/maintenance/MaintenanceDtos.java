package com.machining.aps.maintenance;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class MaintenanceDtos {
    private MaintenanceDtos() {
    }

    public record PlanView(
            long id,
            String equipmentCode,
            String equipmentName,
            String equipmentGroup,
            String title,
            int cycleMonths,
            int dayOfMonth,
            int durationMinutes,
            LocalDateTime nextDueAt,
            LocalDateTime lastDoneAt,
            boolean active,
            String dueState,
            String severity,
            long daysUntilDue,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record EquipmentOption(String code, String name, String machineGroup, boolean active) {
    }

    public record MetaView(
            int urgentDays,
            int warningDays,
            boolean editAllowed,
            LocalDateTime serverTime
    ) {
    }

    public record PlanRequest(
            @NotBlank(message = "请选择设备")
            @Size(max = 32, message = "设备编号不能超过 32 个字符")
            String equipmentCode,

            @NotBlank(message = "请填写保养项目")
            @Size(max = 128, message = "保养项目不能超过 128 个字符")
            String title,

            @Min(value = 1, message = "保养周期至少为 1 个月")
            Integer cycleMonths,

            @Min(value = 1, message = "执行日必须为 1—31 日")
            Integer dayOfMonth,

            @Min(value = 1, message = "保养时长必须大于 0")
            Integer durationMinutes,

            LocalDateTime nextDueAt,
            LocalDateTime lastDoneAt,
            Boolean active
    ) {
    }

    public record CompleteRequest(
            LocalDateTime completedAt,
            @Size(max = 512, message = "完成备注不能超过 512 个字符")
            String note
    ) {
    }
}
