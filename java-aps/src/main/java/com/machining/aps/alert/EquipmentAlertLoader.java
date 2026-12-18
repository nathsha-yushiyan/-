package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.display;
import static com.machining.aps.alert.AlertTexts.humanDuration;
import static com.machining.aps.alert.AlertTexts.isBlank;
import static com.machining.aps.alert.AlertTexts.nonEmpty;

import com.machining.aps.alert.AlertMapper.DowntimeRow;
import com.machining.aps.alert.AlertMapper.LeaveRow;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * 设备/人员异常预警（equipment）：窗口内的设备停机（故障/计划）与人员请假。
 * 已经开始的停机为严重；尚未开始的计划停机/请假为提前告知。
 */
@Component
class EquipmentAlertLoader {

    private final AlertMapper mapper;

    EquipmentAlertLoader(AlertMapper mapper) {
        this.mapper = mapper;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx) {
        LocalDateTime now = ctx.now;
        LocalDateTime to = now.plusDays(ctx.warningDays);
        for (DowntimeRow row : mapper.selectActiveDowntime(now, to)) {
            boolean ongoing = !row.startAt().isAfter(now);
            AlertCandidate c = new AlertCandidate("DOWNTIME:" + row.id(), "DOWNTIME", "equipment",
                    ongoing ? AlertTexts.CRITICAL : AlertTexts.WARNING);
            boolean failure = "failure".equalsIgnoreCase(row.kind());
            c.title = (failure ? "设备故障停机：" : "设备停机：") + row.equipmentCode()
                    + (isBlank(row.equipmentName()) ? "" : " " + row.equipmentName());
            c.message = "停机时间 " + display(row.startAt()) + " 至 " + display(row.endAt())
                    + "；原因：" + nonEmpty(row.reason(), "未填写");
            c.equipmentCode = row.equipmentCode();
            c.equipmentName = row.equipmentName();
            ctx.applyLineDisplay(c, ctx.equipmentLines.get(row.equipmentCode()));
            c.occurredAt = row.startAt();
            c.timeLabel = ongoing
                    ? "已持续 " + humanDuration(Duration.between(row.startAt(), now))
                    : humanDuration(Duration.between(now, row.startAt())) + "后开始";
            c.link = "/exceptions.html";
            c.handlingLabel = ongoing ? "停机中" : "计划停机";
            c.source = "equipment";
            out.add(c);
        }
        for (LeaveRow row : mapper.selectActiveLeave(now, to)) {
            boolean ongoing = !row.startAt().isAfter(now);
            AlertCandidate c = new AlertCandidate("LEAVE:" + row.id(), "LEAVE", "equipment",
                    ongoing ? AlertTexts.WARNING : AlertTexts.INFO);
            c.title = "人员请假：" + row.personName() + "（" + row.personCode() + "）";
            c.message = "请假时间 " + display(row.startAt()) + " 至 " + display(row.endAt())
                    + "；原因：" + nonEmpty(row.reason(), "未填写");
            Set<String> lines = new TreeSet<>();
            if (row.groupCode() != null) {
                String groupLine = ctx.groupLines.get(row.groupCode());
                if (groupLine != null) {
                    lines.add(groupLine);
                }
            }
            lines.addAll(ctx.personLines.getOrDefault(row.personCode(), Set.of()));
            ctx.applyLineDisplay(c, lines);
            c.occurredAt = row.startAt();
            c.timeLabel = ongoing
                    ? "已请假 " + humanDuration(Duration.between(row.startAt(), now))
                    : humanDuration(Duration.between(now, row.startAt())) + "后开始";
            c.link = "/exceptions.html";
            c.handlingLabel = ongoing ? "请假中" : "计划请假";
            c.source = "equipment";
            out.add(c);
        }
    }
}
