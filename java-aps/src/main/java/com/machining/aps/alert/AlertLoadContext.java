package com.machining.aps.alert;

import com.machining.aps.alert.AlertMapper.EquipmentLineRow;
import com.machining.aps.alert.AlertMapper.EquipmentRow;
import com.machining.aps.alert.AlertMapper.LineRow;
import com.machining.aps.alert.AlertMapper.PersonLineRow;
import com.machining.aps.alert.AlertMapper.WorkGroupRow;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 各分类加载器共享的读取上下文：当前时间、紧急/预警天数窗口、产线表，
 * 以及设备/人员与产线的归属关系（同一次预警查看只查一次，供多个加载器复用）。
 */
final class AlertLoadContext {

    final LocalDateTime now;
    final int urgentDays;
    final int warningDays;
    final Map<String, LineRow> lineMap;
    final Map<String, String> equipmentNames = new HashMap<>();
    final Map<String, Set<String>> equipmentLines = new HashMap<>();
    final Map<String, String> groupLines = new HashMap<>();
    final Map<String, Set<String>> personLines = new HashMap<>();

    private AlertLoadContext(LocalDateTime now, int urgentDays, int warningDays,
                             Map<String, LineRow> lineMap) {
        this.now = now;
        this.urgentDays = urgentDays;
        this.warningDays = warningDays;
        this.lineMap = lineMap;
    }

    static AlertLoadContext build(AlertMapper mapper, LocalDateTime now,
                                  int urgentDays, int warningDays,
                                  Map<String, LineRow> lineMap) {
        AlertLoadContext ctx = new AlertLoadContext(now, urgentDays, warningDays, lineMap);
        for (EquipmentRow row : mapper.selectEquipment()) {
            ctx.equipmentNames.put(row.code(), row.name());
        }
        for (EquipmentLineRow row : mapper.selectEquipmentLines()) {
            ctx.equipmentLines.computeIfAbsent(row.equipmentCode(), k -> new TreeSet<>()).add(row.lineCode());
        }
        for (WorkGroupRow row : mapper.selectWorkGroups()) {
            if (row.lineCode() != null) {
                ctx.groupLines.put(row.code(), row.lineCode());
            }
        }
        for (PersonLineRow row : mapper.selectPersonLines()) {
            ctx.personLines.computeIfAbsent(row.personCode(), k -> new TreeSet<>()).add(row.lineCode());
        }
        return ctx;
    }

    /** 按产线编码集合回填候选的 lineCode/lineName/lineCodes（多产线用顿号连接）。 */
    void applyLineDisplay(AlertCandidate candidate, Iterable<String> codes) {
        Set<String> sorted = new TreeSet<>();
        if (codes != null) {
            for (String code : codes) {
                if (code != null) {
                    sorted.add(code);
                }
            }
        }
        candidate.lineCodes = sorted.isEmpty() ? Set.of() : Set.copyOf(sorted);
        if (sorted.isEmpty()) {
            candidate.lineCode = null;
            candidate.lineName = null;
            return;
        }
        candidate.lineCode = sorted.iterator().next();
        candidate.lineName = sorted.stream()
                .map(code -> lineMap.get(code) != null ? lineMap.get(code).name() : code)
                .collect(Collectors.joining("、"));
    }
}
