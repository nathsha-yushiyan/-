package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.agoLabel;
import static com.machining.aps.alert.AlertTexts.display;
import static com.machining.aps.alert.AlertTexts.dueLabel;
import static com.machining.aps.alert.AlertTexts.keyTime;
import static com.machining.aps.alert.AlertTexts.nonEmpty;

import com.machining.aps.alert.AlertMapper.LineRow;
import com.machining.aps.alert.AlertMapper.OutsourcingRow;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 外协跟催预警（outsourcing）：已回厂待验收（提示）、预计回厂逾期（严重）、
 * 紧急天数内待回厂（警告）或更晚待回厂（提示）。
 */
@Component
class OutsourcingAlertLoader {

    private final AlertMapper mapper;

    OutsourcingAlertLoader(AlertMapper mapper) {
        this.mapper = mapper;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx) {
        LocalDateTime now = ctx.now;
        LocalDateTime to = now.plusDays(ctx.warningDays);
        LocalDateTime urgentEnd = now.plusDays(ctx.urgentDays);
        for (OutsourcingRow row : mapper.selectOutsourcingAlerts(to)) {
            if ("RETURNED".equals(row.status())) {
                AlertCandidate c = new AlertCandidate("OUT:" + row.id() + ":RETURNED",
                        "OUTSOURCING_RETURNED", "outsourcing", AlertTexts.INFO);
                c.title = "外协已回厂待验收：" + row.outsourcingNo();
                c.message = "外协单 " + row.outsourcingNo() + "（供应商 "
                        + nonEmpty(row.vendorName(), "未指定") + "）数量 " + row.qty()
                        + "，已回厂待验收；订单 " + row.productionNo()
                        + (row.returnedAt() == null ? "" : "，回厂时间 " + display(row.returnedAt()));
                c.occurredAt = row.returnedAt();
                c.timeLabel = row.returnedAt() == null ? "" : agoLabel(row.returnedAt(), now);
                c.handlingLabel = "待验收";
                c.source = "outsourcing";
                fillOrder(c, row, ctx.lineMap);
                out.add(c);
            } else {
                LocalDateTime expected = row.expectedReturnAt();
                boolean overdue = expected != null && expected.isBefore(now);
                boolean urgent = expected != null && !expected.isAfter(urgentEnd);
                String severity = overdue ? AlertTexts.CRITICAL : urgent ? AlertTexts.WARNING : AlertTexts.INFO;
                String type = overdue ? "OUTSOURCING_OVERDUE" : "OUTSOURCING_DUE";
                AlertCandidate c = new AlertCandidate(
                        "OUT:" + row.id() + ":" + row.status() + ":" + keyTime(expected),
                        type, "outsourcing", severity);
                c.title = (overdue ? "外协逾期未回：" : "外协待回厂：") + row.outsourcingNo();
                c.message = "外协单 " + row.outsourcingNo() + "（供应商 "
                        + nonEmpty(row.vendorName(), "未指定") + "）数量 " + row.qty()
                        + (overdue ? " 已逾期未回" : " 待回厂")
                        + "，预计回厂 " + display(expected) + "；订单 " + row.productionNo();
                c.occurredAt = expected;
                c.timeLabel = dueLabel(expected, now);
                c.handlingLabel = overdue ? "外协逾期未回" : "外协待回厂";
                c.source = "outsourcing";
                fillOrder(c, row, ctx.lineMap);
                out.add(c);
            }
        }
    }

    private void fillOrder(AlertCandidate c, OutsourcingRow row, Map<String, LineRow> lineMap) {
        c.orderId = row.orderId();
        c.productionNo = row.productionNo();
        c.customerOrderNo = row.customerOrderNo();
        c.lineCode = row.lineCode();
        c.lineName = row.lineName() != null ? row.lineName()
                : (row.lineCode() != null && lineMap.get(row.lineCode()) != null
                ? lineMap.get(row.lineCode()).name() : row.lineCode());
        c.lineCodes = row.lineCode() == null ? Set.of() : Set.of(row.lineCode());
        c.link = "/outsourcing.html";
    }
}
