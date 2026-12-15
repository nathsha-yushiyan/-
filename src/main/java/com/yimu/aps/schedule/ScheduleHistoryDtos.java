package com.yimu.aps.schedule;

import java.time.LocalDateTime;
import java.util.List;

/** Read models for saved schedule runs. */
public final class ScheduleHistoryDtos {
    private ScheduleHistoryDtos() {
    }

    public record RunSummary(
            long id,
            String triggerType,
            String status,
            boolean baseline,
            LocalDateTime createdAt,
            int taskCount,
            int unassignedCount
    ) {
    }

    public record RunDetail(
            long id,
            String triggerType,
            LocalDateTime createdAt,
            List<ScheduleDtos.TaskView> tasks
    ) {
    }
}
