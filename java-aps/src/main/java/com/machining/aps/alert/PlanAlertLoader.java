package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.agoLabel;
import static com.machining.aps.alert.AlertTexts.isBlank;

import com.machining.aps.alert.AlertMapper.PlanApprovalRow;
import com.machining.aps.settings.SettingsService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 计划审批与签收预警（plan）：排产版本待审批、审批通过后待产线主管签收。
 * 未启用计划审批流程时返回提示语，前端来源状态面板据此展示。
 */
@Component
class PlanAlertLoader {

    private final AlertMapper mapper;
    private final SettingsService settingsService;

    PlanAlertLoader(AlertMapper mapper, SettingsService settingsService) {
        this.mapper = mapper;
        this.settingsService = settingsService;
    }

    String append(List<AlertCandidate> out, AlertLoadContext ctx) {
        if (!settingsService.getBoolean("approval.enabled", false)) {
            return "当前未启用计划审批流程";
        }
        Map<Long, List<String>> runLineCache = new HashMap<>();
        for (PlanApprovalRow row : mapper.selectPendingPlanApprovals()) {
            if ("APPROVE".equals(row.node())) {
                AlertCandidate c = new AlertCandidate("PLAN:" + row.id(), "PLAN_APPROVE", "plan", AlertTexts.WARNING);
                c.title = "排产计划待审批（版本 #" + row.runId() + "）";
                c.message = "排产版本 #" + row.runId() + " 已提交，等待审批"
                        + (isBlank(row.requestedByName()) ? "" : "；提交人 " + row.requestedByName());
                List<String> codes = runLineCache.computeIfAbsent(row.runId(), mapper::selectRunLineCodes);
                c.lineCodes = Set.copyOf(codes);
                ctx.applyLineDisplay(c, codes);
                c.occurredAt = row.requestedAt();
                c.timeLabel = row.requestedAt() == null ? "" : agoLabel(row.requestedAt(), ctx.now);
                c.link = "/approvals.html";
                c.handlingLabel = "待审批";
                c.source = "plan";
                out.add(c);
            } else if ("SIGN".equals(row.node())) {
                AlertCandidate c = new AlertCandidate("PLAN:" + row.id(), "PLAN_SIGN", "plan", AlertTexts.WARNING);
                String lineLabel = row.lineCode() != null
                        ? (row.lineName() != null ? row.lineName() : row.lineCode()) : "未分线";
                c.title = "排产计划待产线签收（" + lineLabel + "）";
                c.message = "排产版本 #" + row.runId() + " 已审批通过，等待 " + lineLabel + " 车间主管签收"
                        + (isBlank(row.requestedByName()) ? "" : "；审批人 " + row.requestedByName());
                if (row.lineCode() != null) {
                    c.lineCodes = Set.of(row.lineCode());
                    c.lineCode = row.lineCode();
                    c.lineName = lineLabel;
                } else {
                    c.lineCodes = Set.of();
                    c.allScopeOnly = true;
                    c.lineName = "未分线";
                }
                c.occurredAt = row.requestedAt();
                c.timeLabel = row.requestedAt() == null ? "" : agoLabel(row.requestedAt(), ctx.now);
                c.link = "/approvals.html";
                c.handlingLabel = "待签收";
                c.source = "plan";
                out.add(c);
            }
        }
        return null;
    }
}
