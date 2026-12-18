package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.agoLabel;
import static com.machining.aps.alert.AlertTexts.isBlank;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.schedule.ScheduleDtos;
import com.machining.aps.schedule.ScheduleMapper;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import com.machining.aps.schedule.SchedulePersistence.ScheduleRunRow;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 产能瓶颈预警（capacity）：读取已发布排产版本中持久化的负荷指标，
 * 对利用率超过 85% 的设备产生瓶颈预警，≥100% 提级为严重。
 * 返回非 null 字符串表示「来源暂不可用」的提示语（尚无发布版本等）。
 */
@Component
class CapacityAlertLoader {

    private final ScheduleMapper scheduleMapper;
    private final ObjectMapper objectMapper;

    CapacityAlertLoader(ScheduleMapper scheduleMapper, ObjectMapper objectMapper) {
        this.scheduleMapper = scheduleMapper;
        this.objectMapper = objectMapper;
    }

    String append(List<AlertCandidate> out, AlertLoadContext ctx) {
        ScheduleRunRow run = scheduleMapper.selectPublishedRun();
        if (run == null) {
            return "尚无已发布排产版本，暂不统计设备瓶颈";
        }
        if (isBlank(run.metricsJson())) {
            return "已发布排产版本缺少负荷指标，暂不统计设备瓶颈";
        }
        ScheduleDtos.MetricsView metrics;
        try {
            metrics = objectMapper.readValue(run.metricsJson(), ScheduleDtos.MetricsView.class);
        } catch (Exception ex) {
            throw new IllegalStateException("排产负荷指标解析失败", ex);
        }
        if (metrics.bottlenecks() == null) {
            return null;
        }
        LocalDateTime occurredAt = run.publishedAt() != null ? run.publishedAt() : run.createdAt();
        for (ResourceLoad load : metrics.bottlenecks()) {
            boolean critical = load.utilization() >= 1.0;
            AlertCandidate c = new AlertCandidate("BOTTLENECK:" + run.id() + ":" + load.code(),
                    "BOTTLENECK", "capacity", critical ? AlertTexts.CRITICAL : AlertTexts.WARNING);
            String label = isBlank(load.name()) ? load.code() : load.code() + " " + load.name();
            c.title = (critical ? "设备产能超负荷：" : "设备产能瓶颈：") + label;
            c.message = "已发布排产版本 #" + run.id() + " 中设备负荷率 "
                    + Math.round(load.utilization() * 100) + "%（已排 " + load.scheduledMinutes()
                    + " 分钟 / 可用 " + load.capacityMinutes() + " 分钟），超过 85% 瓶颈阈值";
            c.equipmentCode = load.code();
            c.equipmentName = load.name();
            ctx.applyLineDisplay(c, ctx.equipmentLines.get(load.code()));
            c.occurredAt = occurredAt;
            c.timeLabel = occurredAt == null ? "已发布" : agoLabel(occurredAt, ctx.now);
            c.link = "/gantt.html";
            c.handlingLabel = critical ? "产能超负荷" : "产能瓶颈";
            c.source = "capacity";
            out.add(c);
        }
        return null;
    }
}
