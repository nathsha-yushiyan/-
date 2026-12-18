package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.display;
import static com.machining.aps.alert.AlertTexts.dueLabel;
import static com.machining.aps.alert.AlertTexts.isBlank;
import static com.machining.aps.alert.AlertTexts.nonEmpty;

import com.machining.aps.alert.AlertMapper.MaintenanceRow;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 设备保养预警（maintenance）：保养已逾期（严重）、紧急天数内到期（警告）、
 * 预警天数内临期（提示）。
 */
@Component
class MaintenanceAlertLoader {

    private final AlertMapper mapper;

    MaintenanceAlertLoader(AlertMapper mapper) {
        this.mapper = mapper;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx) {
        LocalDateTime now = ctx.now;
        LocalDateTime to = now.plusDays(ctx.warningDays);
        LocalDateTime urgentEnd = now.plusDays(ctx.urgentDays);
        for (MaintenanceRow row : mapper.selectDueMaintenance(to)) {
            String type;
            String severity;
            String handling;
            String prefix;
            if (row.nextDueAt().isBefore(now)) {
                type = "MAINTENANCE_OVERDUE";
                severity = AlertTexts.CRITICAL;
                handling = "保养已逾期";
                prefix = "设备保养已逾期：";
            } else if (!row.nextDueAt().isAfter(urgentEnd)) {
                type = "MAINTENANCE_DUE";
                severity = AlertTexts.WARNING;
                handling = "保养即将到期";
                prefix = "设备保养即将到期：";
            } else {
                type = "MAINTENANCE_SOON";
                severity = AlertTexts.INFO;
                handling = "保养计划临期";
                prefix = "设备保养计划临期：";
            }
            AlertCandidate c = new AlertCandidate("MAINT:" + row.id() + ":" + AlertTexts.keyTime(row.nextDueAt()),
                    type, "maintenance", severity);
            c.title = prefix + row.equipmentCode()
                    + (isBlank(row.equipmentName()) ? "" : " " + row.equipmentName())
                    + " - " + nonEmpty(row.title(), "定期保养");
            c.message = "计划保养时间 " + display(row.nextDueAt()) + "，预计耗时 "
                    + row.durationMinutes() + " 分钟"
                    + (row.lastDoneAt() == null ? "" : "；上次完成 " + display(row.lastDoneAt()));
            c.equipmentCode = row.equipmentCode();
            c.equipmentName = row.equipmentName();
            ctx.applyLineDisplay(c, ctx.equipmentLines.get(row.equipmentCode()));
            c.occurredAt = row.nextDueAt();
            c.timeLabel = dueLabel(row.nextDueAt(), now);
            c.link = "/maintenance.html";
            c.handlingLabel = handling;
            c.source = "maintenance";
            out.add(c);
        }
    }
}
