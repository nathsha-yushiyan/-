package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.agoLabel;
import static com.machining.aps.alert.AlertTexts.humanDuration;
import static com.machining.aps.alert.AlertTexts.isBlank;

import com.machining.aps.alert.AlertMapper.InspectionRow;
import com.machining.aps.alert.AlertMapper.InspectionSlaRow;
import com.machining.aps.alert.AlertMapper.LineRow;
import com.machining.aps.settings.SettingsService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 质量检验预警（quality）：检验单待判定/不合格待处置，
 * 以及首件、IQC 检验超过 SLA 分钟数仍未判定（#60/#94：默认只预警，不阻断批产）。
 */
@Component
class QualityAlertLoader {

    private static final Map<String, String> INSPECTION_TYPES = Map.of(
            "IQC", "来料检验",
            "FIRST_ARTICLE", "首件检验",
            "SELF", "自检",
            "FINAL", "终检",
            "OUTSOURCING_RETURN", "外协回厂复检");

    private final AlertMapper mapper;
    private final SettingsService settingsService;

    QualityAlertLoader(AlertMapper mapper, SettingsService settingsService) {
        this.mapper = mapper;
        this.settingsService = settingsService;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx) {
        LocalDateTime now = ctx.now;
        Map<String, LineRow> lineMap = ctx.lineMap;
        for (InspectionRow row : mapper.selectInspectionAlerts()) {
            String typeLabel = INSPECTION_TYPES.getOrDefault(row.inspectionType(), row.inspectionType());
            AlertCandidate c;
            if ("PENDING".equalsIgnoreCase(row.result())) {
                c = new AlertCandidate("INSP:" + row.id() + ":PENDING",
                        "INSPECTION_PENDING", "quality", AlertTexts.INFO);
                c.title = "检验待判定：" + row.productionNo();
                c.message = typeLabel + "（订单 " + row.productionNo() + "）尚未给出检验结果"
                        + (isBlank(row.defectReason()) ? "" : "；备注：" + row.defectReason());
                c.handlingLabel = "待检/待判定";
            } else {
                c = new AlertCandidate("INSP:" + row.id() + ":" + row.result(),
                        "INSPECTION_FAIL", "quality", AlertTexts.CRITICAL);
                c.title = "检验不合格待处置：" + row.productionNo();
                c.message = typeLabel + "（订单 " + row.productionNo() + "）结果不合格"
                        + (isBlank(row.defectReason()) ? "" : "，原因：" + row.defectReason())
                        + "，尚未登记处置结论";
                c.handlingLabel = "待处置";
            }
            c.orderId = row.orderId();
            c.productionNo = row.productionNo();
            c.customerOrderNo = row.customerOrderNo();
            c.lineCode = row.lineCode();
            c.lineName = row.lineName() != null ? row.lineName()
                    : (row.lineCode() != null && lineMap.get(row.lineCode()) != null
                    ? lineMap.get(row.lineCode()).name() : row.lineCode());
            c.lineCodes = row.lineCode() == null ? Set.of() : Set.of(row.lineCode());
            c.occurredAt = row.inspectedAt();
            c.timeLabel = row.inspectedAt() == null ? "" : agoLabel(row.inspectedAt(), now);
            c.link = "/quality.html";
            c.source = "quality";
            out.add(c);
        }
        appendSla(out, now, lineMap);
    }

    private void appendSla(List<AlertCandidate> out, LocalDateTime now, Map<String, LineRow> lineMap) {
        int firstArticleSlaMinutes = settingsService.getInt("quality.first_article_sla_minutes", 60);
        int iqcSlaMinutes = settingsService.getInt("quality.iqc_sla_minutes", 480);
        for (InspectionSlaRow row : mapper.selectPendingInspectionSla()) {
            int slaMinutes = "IQC".equals(row.inspectionType())
                    ? iqcSlaMinutes : firstArticleSlaMinutes;
            if (slaMinutes <= 0 || row.createdAt() == null) {
                continue;
            }
            long elapsedMinutes = Duration.between(row.createdAt(), now).toMinutes();
            if (elapsedMinutes <= slaMinutes) {
                continue;
            }
            boolean iqc = "IQC".equals(row.inspectionType());
            AlertCandidate c = new AlertCandidate("INSP_SLA:" + row.id(),
                    iqc ? "IQC_SLA_OVERDUE" : "FIRST_ARTICLE_SLA_OVERDUE",
                    "quality", AlertTexts.WARNING);
            c.title = (iqc ? "来料检验超时未判定：" : "首件检验超时未判定：") + row.productionNo();
            c.message = (iqc ? "来料检验" : "首件检验") + "（订单 " + row.productionNo() + "）"
                    + (isBlank(row.customerOrderNo()) ? "" : "（客户单号 " + row.customerOrderNo() + "）")
                    + "待判定已 " + humanDuration(Duration.between(row.createdAt(), now))
                    + "，超过 " + slaMinutes + " 分钟的 SLA 目标，请尽快"
                    + (iqc ? "完成来料检验" : "完成首件判定后放行批产");
            c.orderId = row.orderId();
            c.productionNo = row.productionNo();
            c.customerOrderNo = row.customerOrderNo();
            c.lineCode = row.lineCode();
            c.lineName = row.lineName() != null ? row.lineName()
                    : (row.lineCode() != null && lineMap.get(row.lineCode()) != null
                    ? lineMap.get(row.lineCode()).name() : row.lineCode());
            c.lineCodes = row.lineCode() == null ? Set.of() : Set.of(row.lineCode());
            c.occurredAt = row.createdAt().plusMinutes(slaMinutes);
            c.timeLabel = "已超时 " + humanDuration(Duration.ofMinutes(elapsedMinutes - slaMinutes));
            c.link = "/quality.html";
            c.handlingLabel = iqc ? "IQC 待判定超时" : "首件待判定超时";
            c.source = "quality";
            out.add(c);
        }
    }
}
