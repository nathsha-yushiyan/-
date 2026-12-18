package com.machining.aps.alert;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 预警候选：由各分类的 {@code *AlertLoader} 从业务数据中计算产生，
 * 再经 {@link AlertService} 按数据权限与查询条件过滤、排序后返回给前端。
 *
 * <p>包内可见、字段可变：加载器一条数据要逐个填充标题、产线等十余个字段，
 * 用可变对象比巨型构造器或 builder 更直接。
 */
final class AlertCandidate {

    final String alertKey;
    final String type;
    final String category;
    final String severity;
    String title = "";
    String message = "";
    Long orderId;
    String productionNo;
    String customerOrderNo;
    String equipmentCode;
    String equipmentName;
    String lineCode;
    String lineName;
    LocalDateTime occurredAt;
    String timeLabel = "";
    String link;
    String handlingLabel = "";
    String source;
    Set<String> lineCodes = Set.of();
    boolean allScopeOnly;

    AlertCandidate(String alertKey, String type, String category, String severity) {
        this.alertKey = alertKey;
        this.type = type;
        this.category = category;
        this.severity = severity;
        this.source = category;
    }
}
