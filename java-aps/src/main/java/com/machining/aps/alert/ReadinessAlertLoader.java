package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.dueLabel;
import static com.machining.aps.alert.AlertTexts.isBlank;

import com.machining.aps.readiness.ReadinessDtos.ReadinessView;
import com.machining.aps.readiness.ReadinessService;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 齐套与交期预警（delivery / readiness 两个分类）：
 * 交期逾期/紧急/临近，以及未齐套、准备逾期/紧急/临近。
 * 数据来自 {@link ReadinessService} 的齐套风险视图。
 */
@Component
class ReadinessAlertLoader {

    private final ReadinessService readinessService;

    ReadinessAlertLoader(ReadinessService readinessService) {
        this.readinessService = readinessService;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx) {
        var lineMap = ctx.lineMap;
        var now = ctx.now;
        for (ReadinessView v : readinessService.activeViews()) {
            String risk = v.risk();
            if (risk == null || "READY".equals(risk) || "DONE".equals(risk) || "CANCELLED".equals(risk)) {
                continue;
            }
            String lineName = v.lineName() != null ? v.lineName()
                    : (v.lineCode() != null && lineMap.get(v.lineCode()) != null
                    ? lineMap.get(v.lineCode()).name() : v.lineCode());
            Set<String> lineCodes = v.lineCode() == null ? Set.of() : Set.of(v.lineCode());

            if (v.deliveryOverdue() || v.dueUrgent() || v.dueSoon()) {
                String type;
                String severity;
                String handling;
                String prefix;
                if (v.deliveryOverdue()) {
                    type = "DUE_OVERDUE";
                    severity = AlertTexts.CRITICAL;
                    handling = "交期已逾期";
                    prefix = "订单交期已逾期：";
                } else if (v.dueUrgent()) {
                    type = "DUE_URGENT";
                    severity = AlertTexts.WARNING;
                    handling = "交期紧急";
                    prefix = "订单交期紧急：";
                } else {
                    type = "DUE_SOON";
                    severity = v.ready() ? AlertTexts.INFO : AlertTexts.WARNING;
                    handling = "交期临近";
                    prefix = "订单交期临近：";
                }
                AlertCandidate c = new AlertCandidate("DUE:" + v.orderId() + ":" + AlertTexts.keyTime(v.dueAt()),
                        type, "delivery", severity);
                c.title = prefix + v.productionNo();
                c.message = "订单 " + v.productionNo()
                        + (isBlank(v.customerOrderNo()) ? "" : "（客户单号 " + v.customerOrderNo() + "）")
                        + (isBlank(lineName) ? "" : "，产线 " + lineName)
                        + "，交期 " + AlertTexts.display(v.dueAt())
                        + "；当前" + (v.ready() ? "已齐套" : "尚未齐套");
                c.orderId = v.orderId();
                c.productionNo = v.productionNo();
                c.customerOrderNo = v.customerOrderNo();
                c.lineCode = v.lineCode();
                c.lineName = lineName;
                c.lineCodes = lineCodes;
                c.occurredAt = v.dueAt();
                c.timeLabel = dueLabel(v.dueAt(), now);
                c.link = "/readiness.html?orderId=" + v.orderId();
                c.handlingLabel = handling;
                c.source = "delivery";
                out.add(c);
            }

            if (!v.ready()) {
                String type;
                String severity;
                String handling;
                String prefix;
                if (v.preparationOverdue()) {
                    type = "PREP_OVERDUE";
                    severity = AlertTexts.CRITICAL;
                    handling = "准备逾期";
                    prefix = "齐套准备已逾期：";
                } else if ("READINESS_URGENT".equals(risk) || "PREPARATION_URGENT".equals(risk)) {
                    type = "PREP_URGENT";
                    severity = AlertTexts.WARNING;
                    handling = "准备紧急";
                    prefix = "齐套准备紧急：";
                } else if ("READINESS_SOON".equals(risk)) {
                    type = "PREP_SOON";
                    severity = AlertTexts.WARNING;
                    handling = "准备临近";
                    prefix = "齐套准备临近：";
                } else if ("PREPARATION_SOON".equals(risk)) {
                    type = "PREP_SOON";
                    severity = AlertTexts.INFO;
                    handling = "准备计划临期";
                    prefix = "齐套准备计划临期：";
                } else {
                    type = "PREP_NOT_READY";
                    severity = AlertTexts.WARNING;
                    handling = "尚未齐套";
                    prefix = "订单尚未齐套：";
                }
                String missing = missingText(v);
                List<String> missingConditions = v.missingConditions();
                String handlingLabel = missingConditions != null && !missingConditions.isEmpty()
                        ? "缺：" + String.join("、", missingConditions) : handling;
                AlertCandidate c = new AlertCandidate("PREP:" + v.orderId() + ":" + AlertTexts.keyTime(v.requiredAt()),
                        type, "readiness", severity);
                c.title = prefix + v.productionNo();
                c.message = "订单 " + v.productionNo()
                        + (isBlank(v.customerOrderNo()) ? "" : "（客户单号 " + v.customerOrderNo() + "）")
                        + (isBlank(lineName) ? "" : "，产线 " + lineName)
                        + "，齐套要求时间 " + AlertTexts.display(v.requiredAt())
                        + "，交期 " + AlertTexts.display(v.dueAt())
                        + (isBlank(missing) ? "" : "；" + missing)
                        + (isBlank(v.ownerPersonName()) ? "" : "；责任人 " + v.ownerPersonName());
                c.orderId = v.orderId();
                c.productionNo = v.productionNo();
                c.customerOrderNo = v.customerOrderNo();
                c.lineCode = v.lineCode();
                c.lineName = lineName;
                c.lineCodes = lineCodes;
                c.occurredAt = v.requiredAt();
                c.timeLabel = dueLabel(v.requiredAt(), now);
                c.link = "/readiness.html?orderId=" + v.orderId();
                c.handlingLabel = handlingLabel;
                c.source = "readiness";
                out.add(c);
            }
        }
    }

    private String missingText(ReadinessView v) {
        if (!isBlank(v.missingReason())) {
            return "缺项：" + v.missingReason();
        }
        if (v.missingConditions() != null && !v.missingConditions().isEmpty()) {
            return "缺项：" + String.join("、", v.missingConditions());
        }
        return "";
    }
}
