package com.machining.aps.kpi;

import com.machining.aps.common.ApiException;

import java.util.List;

/** Stable, whitelisted CSV/detail types. No client-supplied SQL identifiers. */
public enum KpiDetailType {
    DELIVERY("交付批次", "delivery_batch.received_at（实际签收日期）", List.of(
            new KpiDtos.Column("id", "交付批次ID"),
            new KpiDtos.Column("deliveryNo", "交付单号"),
            new KpiDtos.Column("productionNo", "生产编号"),
            new KpiDtos.Column("customerCode", "客户编码"),
            new KpiDtos.Column("lineCode", "产线"),
            new KpiDtos.Column("qty", "交付数量"),
            new KpiDtos.Column("dueAt", "客户交期"),
            new KpiDtos.Column("receivedAt", "实际签收时间"),
            new KpiDtos.Column("onTime", "是否准时"),
            new KpiDtos.Column("lateCalendarDays", "延期自然日"),
            new KpiDtos.Column("lateElapsedDays", "延期24小时日"),
            new KpiDtos.Column("receiver", "签收人")
    )),
    REPORT("报工流水", "work_report.reported_at（系统报工提交时间）", List.of(
            new KpiDtos.Column("id", "报工ID"),
            new KpiDtos.Column("productionNo", "生产编号"),
            new KpiDtos.Column("customerCode", "客户编码"),
            new KpiDtos.Column("lineCode", "产线"),
            new KpiDtos.Column("operationName", "工序"),
            new KpiDtos.Column("personCode", "人员编码"),
            new KpiDtos.Column("personName", "人员"),
            new KpiDtos.Column("groupCode", "当前班组"),
            new KpiDtos.Column("equipmentCode", "设备编码"),
            new KpiDtos.Column("goodQty", "合格数（工序口径）"),
            new KpiDtos.Column("scrapQty", "报废数"),
            new KpiDtos.Column("actualMinutes", "实际分钟"),
            new KpiDtos.Column("startedAt", "实际开始"),
            new KpiDtos.Column("endedAt", "实际结束"),
            new KpiDtos.Column("reportedAt", "报工提交时间"),
            new KpiDtos.Column("reportDelayHours", "结束至报工小时"),
            new KpiDtos.Column("timely24h", "24小时内报工")
    )),
    REWORK("返工单", "rework_task.created_at（返工单创建日期）", List.of(
            new KpiDtos.Column("id", "返工单ID"),
            new KpiDtos.Column("productionNo", "生产编号"),
            new KpiDtos.Column("customerCode", "客户编码"),
            new KpiDtos.Column("lineCode", "产线"),
            new KpiDtos.Column("lotNo", "批次"),
            new KpiDtos.Column("operationName", "工序"),
            new KpiDtos.Column("qty", "返工数量"),
            new KpiDtos.Column("qualityLoss", "已存质量损失金额"),
            new KpiDtos.Column("status", "状态"),
            new KpiDtos.Column("reason", "原因"),
            new KpiDtos.Column("createdAt", "创建时间"),
            new KpiDtos.Column("closedAt", "关闭时间")
    )),
    INSPECTION("检验记录", "inspection_record.inspected_at（检验日期）", List.of(
            new KpiDtos.Column("id", "检验记录ID"),
            new KpiDtos.Column("productionNo", "生产编号"),
            new KpiDtos.Column("customerCode", "客户编码"),
            new KpiDtos.Column("lineCode", "产线"),
            new KpiDtos.Column("inspectionType", "检验类型"),
            new KpiDtos.Column("result", "结论"),
            new KpiDtos.Column("defectReason", "缺陷原因"),
            new KpiDtos.Column("disposition", "处置"),
            new KpiDtos.Column("inspectorPersonCode", "检验员"),
            new KpiDtos.Column("inspectedAt", "检验时间")
    )),
    OUTSOURCING("外协返回", "outsourcing_order.returned_at（实际返回日期）", List.of(
            new KpiDtos.Column("id", "外协单ID"),
            new KpiDtos.Column("outsourcingNo", "外协单号"),
            new KpiDtos.Column("vendorName", "外协厂商"),
            new KpiDtos.Column("productionNo", "生产编号"),
            new KpiDtos.Column("customerCode", "客户编码"),
            new KpiDtos.Column("lineCode", "产线"),
            new KpiDtos.Column("qty", "外协数量"),
            new KpiDtos.Column("sentAt", "发出时间"),
            new KpiDtos.Column("expectedReturnAt", "期望返回时间"),
            new KpiDtos.Column("returnedAt", "实际返回时间"),
            new KpiDtos.Column("onTime", "是否准时返回"),
            new KpiDtos.Column("lateCalendarDays", "延期自然日"),
            new KpiDtos.Column("status", "状态")
    ));

    private final String label;
    private final String dateBasis;
    private final List<KpiDtos.Column> columns;

    KpiDetailType(String label, String dateBasis, List<KpiDtos.Column> columns) {
        this.label = label;
        this.dateBasis = dateBasis;
        this.columns = List.copyOf(columns);
    }

    public String type() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public String label() {
        return label;
    }

    public String dateBasis() {
        return dateBasis;
    }

    public List<KpiDtos.Column> columns() {
        return columns;
    }

    public static KpiDetailType parse(String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("请选择明细类型 type");
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("不支持的 KPI 明细类型：" + value);
        }
    }
}
