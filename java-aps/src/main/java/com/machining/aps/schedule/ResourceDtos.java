package com.machining.aps.schedule;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class ResourceDtos {
    private ResourceDtos() {
    }

    public record DowntimeRequest(
            @NotBlank(message = "请选择设备")
            @Size(max = 32)
            String equipmentCode,

            @NotNull(message = "请选择停机开始时间")
            LocalDateTime startAt,

            @NotNull(message = "请选择停机结束时间")
            LocalDateTime endAt,

            @NotBlank(message = "请填写停机原因")
            @Size(max = 256, message = "原因不能超过 256 个字符")
            String reason,

            @Pattern(regexp = "failure|maintenance|other", message = "停机类型不正确")
            String kind
    ) {
    }

    public record LeaveRequest(
            @NotBlank(message = "请选择人员")
            @Size(max = 32)
            String personCode,

            @NotNull(message = "请选择请假开始时间")
            LocalDateTime startAt,

            @NotNull(message = "请选择请假结束时间")
            LocalDateTime endAt,

            @NotBlank(message = "请填写请假原因")
            @Size(max = 256, message = "原因不能超过 256 个字符")
            String reason
    ) {
    }

    public record DowntimeView(
            long id,
            String equipmentCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            String kind,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
        static DowntimeView from(SchedulePersistence.DowntimeRow row) {
            return new DowntimeView(row.id(), row.equipmentCode(), row.startAt(), row.endAt(),
                    row.reason(), row.kind(), row.cancelled(), row.createdAt());
        }
    }

    public record LeaveView(
            long id,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
        static LeaveView from(SchedulePersistence.LeaveRow row) {
            return new LeaveView(row.id(), row.personCode(), row.startAt(), row.endAt(),
                    row.reason(), row.cancelled(), row.createdAt());
        }
    }
}
