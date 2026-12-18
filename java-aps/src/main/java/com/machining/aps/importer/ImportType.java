package com.machining.aps.importer;

import java.util.Arrays;
import java.util.List;

public enum ImportType {
    EQUIPMENT,
    PERSON,
    WIP_ORDER,
    ROUTE_HOURS,
    HISTORY_PLAN;

    public static ImportType parse(String value) {
        if (value == null || value.isBlank()) {
            throw ImportErrors.badRequest("请选择导入类型");
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw ImportErrors.badRequest("不支持的导入类型：" + value);
        }
    }

    public List<FieldSpec> fields() {
        return switch (this) {
            case EQUIPMENT -> List.of(
                    required("code", "设备编码", "设备编号", "设备代码", "机台编码", "机台编号", "资产编号", "设备ID"),
                    required("name", "设备名称", "机台名称", "设备名"),
                    required("machineGroup", "设备组", "设备分组", "机台组别", "加工组", "设备类型", "工种"),
                    optional("spec", "规格型号", "设备规格", "规格", "型号"),
                    optional("maxSize", "最大尺寸", "加工尺寸范围", "尺寸范围", "最大工件尺寸", "工件尺寸"),
                    optional("lineCodes", "产线编码", "所属产线", "产线关系", "生产线编码", "产线", "生产线")
            );
            case PERSON -> List.of(
                    required("code", "人员编号", "人员编码", "员工编号", "工号", "人员代码", "员工代码"),
                    required("name", "人员姓名", "员工姓名", "姓名"),
                    optional("skillLevel", "技能等级", "技能级别", "等级"),
                    optional("equipmentCodes", "可操作设备", "设备资格", "资格设备", "具备设备", "操作设备",
                            "技能设备", "设备编码", "机台编码", "加工机台")
            );
            case WIP_ORDER, HISTORY_PLAN -> wipFields(this);
            case ROUTE_HOURS -> List.of(
                    required("routeCode", "工艺路线", "路线编码", "路线编号", "工艺编码", "工艺路线编号", "工艺编号"),
                    optional("lineCode", "产线编码", "所属产线", "生产线编码", "产线", "生产线"),
                    optional("productName", "产品名称", "零件名称", "工件名称", "品名", "零件名"),
                    optional("seqNo", "工序序号", "序号", "工序号", "工序顺序", "顺序号"),
                    required("operationName", "工序名称", "加工工序内容", "工序内容", "加工内容", "工序"),
                    optional("operationGroup", "工序组", "工序组别", "操作组", "工种", "加工组", "工序类别"),
                    optional("setupMinutes", "首件调试（准备工时）", "首件调试(准备工时)", "首件调试",
                            "准备工时", "调试工时", "调机时间"),
                    optional("unitMinutes", "单件加工时间", "单件加工工时", "单件工时", "单件时间", "单件分钟"),
                    optional("equipmentCode", "加工机台", "机台", "设备编码", "设备编号", "机台编号")
            );
        };
    }

    public FieldSpec field(String name) {
        return fields().stream().filter(field -> field.name().equals(name)).findFirst().orElse(null);
    }

    public List<String> templateHeaders() {
        return fields().stream().map(field -> field.aliases().getFirst()).toList();
    }

    public List<String> templateExample() {
        return switch (this) {
            case EQUIPMENT -> List.of("V-EQ-001", "虚拟加工中心", "V-CNC", "虚拟规格", "medium", "V-LINE-01");
            case PERSON -> List.of("V-PERSON-001", "虚拟人员", "中级", "V-EQ-001");
            case WIP_ORDER -> List.of("V-PROD-001", "V-CUSTOMER-001", "虚拟零件", "10", "8", "2",
                    "2026-12-31 18:00", "small", "V-ROUTE-001", "V-LINE-01", "V-DRAWING-001", "", "是", "是");
            case ROUTE_HOURS -> List.of("V-ROUTE-001", "V-LINE-01", "虚拟零件", "1", "虚拟工序", "V-CNC",
                    "30", "2.5", "V-EQ-001");
            case HISTORY_PLAN -> List.of("V-HISTORY-001", "V-CUSTOMER-H01", "虚拟历史零件", "10", "10", "0",
                    "2026-12-31 18:00", "small", "V-ROUTE-001", "V-LINE-01", "V-DRAWING-001", "",
                    "是", "是", "2026-12-20 08:00", "2026-12-20 10:00");
        };
    }

    private static List<FieldSpec> wipFields(ImportType type) {
        List<FieldSpec> base = new java.util.ArrayList<>(List.of(
                optional("productionNo", "生产编号", "生产单号", "制造编号", "工单号", "生产工单号"),
                required("customerOrderNo", "客户订单号", "客户订单编号", "订单编号", "销售订单号", "客户单号", "订单号"),
                required("productName", "零件名称", "产品名称", "工件名称", "品名", "零件名"),
                required("qty", "数量", "订单数量", "生产数量", "计划数量", "总数量", "订单数"),
                optional("remainingQty", "未完成数量", "剩余数量", "未完工数量", "未完成数", "剩余数",
                        "待加工数量", "欠数", "未交数量"),
                optional("completedQty", "完成数量", "已完成数量", "完工数量", "已完工数量"),
                required("dueAt", "要求交期", "交期", "交货日期", "要求交货日期", "计划交期", "交付日期",
                        "客户交期", "要求到货日期"),
                required("sizeCode", "工件尺寸", "尺寸类别", "尺寸", "工件大小"),
                optional("routeCode", "工艺路线", "路线编码", "路线编号", "工艺编码", "工艺路线编号", "工艺编号"),
                optional("lineCode", "产线编码", "所属产线", "生产线编码", "产线", "生产线"),
                optional("drawingNo", "图号", "图纸编号", "零件图号", "图纸号"),
                optional("readyAt", "可开工日期", "可开工时间", "齐套日期", "齐套时间", "准备完成时间", "就绪时间"),
                optional("materialReady", "物料就绪", "材料齐套", "物料齐套"),
                optional("programReady", "程序就绪", "程序齐套", "编程就绪")
        ));
        if (type == HISTORY_PLAN) {
            base.add(optional("plannedStartAt", "计划开始时间", "计划开始", "开始时间"));
            base.add(optional("plannedEndAt", "计划结束时间", "计划完成时间", "结束时间"));
        }
        return List.copyOf(base);
    }

    private static FieldSpec required(String name, String... aliases) {
        return new FieldSpec(name, Arrays.asList(aliases), true);
    }

    private static FieldSpec optional(String name, String... aliases) {
        return new FieldSpec(name, Arrays.asList(aliases), false);
    }

    public record FieldSpec(String name, List<String> aliases, boolean required) {
    }
}
