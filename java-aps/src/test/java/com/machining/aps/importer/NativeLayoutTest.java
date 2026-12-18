package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 厂家原生表格直导适配器的单元测试：设备清单、人员技能表、在制总表、工时定额卡片。 */
class NativeLayoutTest {

    private final SpreadsheetParser parser = new SpreadsheetParser();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void expandsCombinedEquipmentCodesAndInfersGroupAndSize() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("2307");
            write(sheet, 0, "设备总清单");
            write(sheet, 1, "序号", "设备名称", "设备编号", "品牌", "数量", "设备型号", "行程范围", "备注");
            write(sheet, 2, 1, "五轴加工中心", "YM-SC-CNC06、08", "北京精雕", 2, "JDGR500",
                    "500*400", "加工精度0.005，主轴24000转");
            write(sheet, 3, 2, "车床", "L07/08", "沈阳", 2, "CAK40", "300*300", null);
        });

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT, bytes, "设备清单2509.xls", null);

        assertThat(parsed.rows()).hasSize(4);
        assertThat(parsed.rows()).allSatisfy(row -> assertThat(row.valid()).isTrue());
        assertThat(parsed.rows().get(0).normalized.get("code")).isEqualTo("YM-SC-CNC06");
        assertThat(parsed.rows().get(1).normalized.get("code")).isEqualTo("YM-SC-CNC08");
        assertThat(parsed.rows().get(0).normalized.get("machineGroup")).isEqualTo("五轴加工中心");
        assertThat(parsed.rows().get(0).normalized.get("maxSize")).isEqualTo("small");
        assertThat(parsed.rows().get(0).normalized.get("spec")).isEqualTo("北京精雕 JDGR500");
        assertThat(parsed.rows().get(2).normalized.get("code")).isEqualTo("L07");
        assertThat(parsed.rows().get(3).normalized.get("code")).isEqualTo("L08");
        assertThat(parsed.rows().get(2).normalized.get("machineGroup")).isEqualTo("车床");
        assertThat(parsed.warnings())
                .anyMatch(message -> message.contains("合并编号"))
                .anyMatch(message -> message.contains("加工精度"));
    }

    @Test
    void mapsWorkshopToLineCodeForMainEquipmentList() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("设备");
            write(sheet, 0, "序号", "设备名称", "设备编号", "品牌", "数量", "设备型号", "行程范围", "备注", "隶属车间");
            write(sheet, 1, 1, "龙门加工中心", "YM-SC-LM01", "济南二机", 1, "GMC20",
                    "6米5长尺寸", null, "精 工 车 间");
        });
        JsonNode mapping = objectMapper.readTree(
                "{\"native\":{\"lineCodeMap\":{\"精工车间\":\"L01\"}}}");

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT, bytes, "主要设备清单.xlsx", mapping);

        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().getFirst().normalized.get("maxSize")).isEqualTo("long");
        assertThat(parsed.rows().getFirst().normalized.get("lineCodes")).isEqualTo(List.of("L01"));
    }

    @Test
    void importsPersonnelSheetWithForwardFilledDepartmentAndGeneratedCodes() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("人员");
            write(sheet, 0, "现有人员技能等级划分");
            write(sheet, 1, "序号", "部门", "工种", "姓名", "从业年限", "技能水平定级");
            write(sheet, 2, 1, "车 铣 恒 温 车 间", "数控", "张三", 8, "高级");
            write(sheet, 3, 2, null, "数控", "李四", 3, "中级");
            write(sheet, 4, 3, "技\n术", "工艺", "王五", 5, "高级");
            sheet.addMergedRegion(new CellRangeAddress(2, 3, 1, 1));
        });

        ParsedImport.File parsed = parser.parse(ImportType.PERSON, bytes, "现有人员技能等级划分.xlsx", null);

        assertThat(parsed.rows()).hasSize(3);
        assertThat(parsed.rows()).allSatisfy(row -> assertThat(row.valid()).isTrue());
        assertThat(parsed.rows().get(0).normalized.get("code")).isEqualTo("P001");
        assertThat(parsed.rows().get(1).normalized.get("code")).isEqualTo("P002");
        assertThat(parsed.rows().get(0).normalized.get("name")).isEqualTo("张三");
        assertThat(parsed.rows().get(0).normalized.get("skillLevel")).isEqualTo("高级");
        assertThat(parsed.rows().get(1).raw).containsEntry("部门", "车铣恒温车间");
        assertThat(parsed.rows().get(2).raw).containsEntry("部门", "技术");
    }

    @Test
    void masksPersonnelNamesWhenDesensitizeEnabled() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("人员");
            write(sheet, 0, "序号", "部门", "工种", "姓名", "从业年限", "技能水平定级");
            write(sheet, 1, 1, "一车间", "数控", "张三", 8, "高级");
        });
        JsonNode mapping = objectMapper.readTree("{\"desensitize\":true,\"native\":{\"personCodePrefix\":\"YM\"}}");

        ParsedImport.File parsed = parser.parse(ImportType.PERSON, bytes, "p.xlsx", mapping);

        assertThat(parsed.rows().getFirst().normalized.get("code")).isEqualTo("YM001");
        assertThat(parsed.rows().getFirst().normalized.get("name")).isEqualTo("张**");
        assertThat(parsed.rows().getFirst().raw).containsEntry("姓名", "张**");
    }

    @Test
    void filtersFinishedWipRowsAndAppliesFallbacks() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("生产总表");
            // 多行表头（R2-R4），这里列名集中放在第二行
            write(sheet, 0, "生产在制总表");
            write(sheet, 1, "生产编号", "订单编号", "下单日期", "客户编号", "零件图号", "零件名称",
                    "质量编号/系列号", "数量", "未完成数量", null, "交付状态", "在制品状态");
            write(sheet, 2, "YM26-001-1", null, "20260105", "KH001", "D-100", "接头",
                    "ZL20260001", 5, 2, null, null, "在制");
            write(sheet, 3, "YM26-001-2", "SO-2", "20260105", "KH002", "D-200", "支座",
                    "ZL20260002", 3, 0, null, "已交付", "完成");
            write(sheet, 4, "YM26-001-3", null, "20260105", "KH003", "D-300", "长桁接头",
                    "ZL20260003", 4, 1, null, null, "在制");
        });
        JsonNode mapping = objectMapper.readTree("{\"desensitize\":true}");

        ParsedImport.File parsed = parser.parse(ImportType.WIP_ORDER, bytes, "生产在制总表参考.xlsx", mapping);

        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows()).allSatisfy(row -> assertThat(row.valid()).isTrue());
        ParsedImport.Row first = parsed.rows().get(0);
        assertThat(first.normalized.get("customerOrderNo")).isEqualTo("YM26-001-1");
        assertThat(first.normalized.get("dueAt")).isEqualTo("2026-01-05T23:59:00");
        assertThat(first.normalized.get("sizeCode")).isEqualTo("medium");
        assertThat(first.raw).containsEntry("质量编号/系列号", "ZL****");
        assertThat(first.warnings).anyMatch(message -> message.contains("订单编号缺失"));
        assertThat(parsed.rows().get(1).normalized.get("sizeCode")).isEqualTo("long");
        assertThat(parsed.warnings()).anyMatch(message -> message.contains("已过滤"));
    }

    @Test
    void toleratesFreeTextAndMisalignedDueDateColumns() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("生产总表");
            write(sheet, 0, "生产编号", "订单编号", "下单日期", "客户编号", "零件图号", "零件名称",
                    "质量编号/系列号", "数量", "未完成数量", null, "交付状态", "在制品状态",
                    "加工", "已报计划交付日期");
            // 主表交期列被写成口语化交付说明
            write(sheet, 1, "YM26-002-1", null, "20260105", "KH001", "D-100", "接头",
                    null, 5, 2, null, null, "在制", "铣", "8/10交付15件.剩余8/18交付完");
            // 主表交期缺失，右侧扩展区“要求交期”列与材料列错位，填入了材料牌号
            Row extra = sheet.getRow(1);
            extra.createCell(30).setCellValue("7050-T7451  AMS 4050");
            Row header = sheet.getRow(0);
            header.createCell(30).setCellValue("要求交期");
        });

        ParsedImport.File parsed = parser.parse(ImportType.WIP_ORDER, bytes, "生产在制总表参考.xlsx", null);

        assertThat(parsed.rows()).hasSize(1);
        ParsedImport.Row row = parsed.rows().getFirst();
        assertThat(row.valid()).isTrue();
        assertThat(row.normalized.get("dueAt")).isEqualTo("2026-01-05T23:59:00");
        assertThat(row.warnings)
                .anyMatch(message -> message.contains("不是可识别日期"))
                .anyMatch(message -> message.contains("录入可能错位"));
    }

    @Test
    void pivotsQuotaCardIntoRouteOperations() throws Exception {
        byte[] bytes = write(workbook -> {
            Sheet sheet = workbook.createSheet("Sheet1 (3)");
            write(sheet, 0, "序号", "图片展示", "图号", "名称", "材料牌号", "材料规格", "财务审核工时",
                    "10", null, null, null, "15");
            write(sheet, 1, null, null, null, null, null, null, null,
                    "加工机台", "加工工序内容", "首件调试（准备工时）", "单件加工时间",
                    "加工机台", "加工工序内容", "首件调试（准备工时）", "单件加工时间");
            write(sheet, 2, 1, null, "D531-001", "梁零件", "7050", "2770*100", null,
                    "钳工", "打吊环孔", null, null,
                    "龙门", "光面铣压位", 180, 120);
            write(sheet, 3, 2, null, "D531-002", null, "7050", "100*100", null,
                    "CNC", "铣基准孔", 120, 20,
                    "质量", "检验", null, null);
        });
        JsonNode mapping = objectMapper.readTree("{\"native\":{\"defaultLineCode\":\"L01\"}}");

        ParsedImport.File parsed = parser.parse(ImportType.ROUTE_HOURS, bytes, "技术工时统计-参考.xlsm", mapping);

        assertThat(parsed.rows()).hasSize(4);
        assertThat(parsed.rows()).allSatisfy(row -> assertThat(row.valid()).isTrue());
        ParsedImport.Row r1 = parsed.rows().get(0);
        assertThat(r1.normalized.get("routeCode")).isEqualTo("D531-001");
        assertThat(r1.normalized.get("seqNo")).isEqualTo(1);
        assertThat(r1.normalized.get("operationGroup")).isEqualTo("钳工");
        assertThat(r1.normalized.get("operationName")).isEqualTo("打吊环孔");
        assertThat(r1.normalized.get("lineCode")).isEqualTo("L01");
        ParsedImport.Row r2 = parsed.rows().get(1);
        assertThat(r2.normalized.get("seqNo")).isEqualTo(2);
        assertThat(r2.normalized.get("operationGroup")).isEqualTo("龙门");
        assertThat(r2.normalized.get("setupMinutes")).isEqualTo(180.0);
        assertThat(r2.normalized.get("unitMinutes")).isEqualTo(120.0);
        ParsedImport.Row r3 = parsed.rows().get(2);
        assertThat(r3.normalized.get("routeCode")).isEqualTo("D531-002");
        assertThat(r3.normalized.get("productName")).isEqualTo("D531-002");
        assertThat(r3.warnings).anyMatch(message -> message.contains("名称缺失"));
        ParsedImport.Row r4 = parsed.rows().get(3);
        assertThat(r4.normalized.get("operationGroup")).isEqualTo("质量");
        assertThat(r4.normalized.get("operationName")).isEqualTo("检验");
        assertThat(r4.warnings).anyMatch(message -> message.contains("非机加工序"));
    }

    @Test
    void standardTemplatesStillUseGenericAssembler() throws Exception {
        byte[] equipment = write(workbook -> {
            Sheet sheet = workbook.createSheet("设备");
            write(sheet, 0, "设备编码", "设备名称", "设备组", "规格型号", "最大尺寸", "产线编码");
            write(sheet, 1, "V-EQ-001", "虚拟加工中心", "V-CNC", "规格A", "medium", "V-LINE-01");
        });
        ParsedImport.File equipmentFile =
                parser.parse(ImportType.EQUIPMENT, equipment, "template.xlsx", null);
        assertThat(equipmentFile.rows()).hasSize(1);
        assertThat(equipmentFile.rows().getFirst().normalized.get("code")).isEqualTo("V-EQ-001");
        assertThat(equipmentFile.warnings())
                .noneMatch(message -> message.contains("厂家原生设备清单"));

        byte[] wip = write(workbook -> {
            Sheet sheet = workbook.createSheet("在制");
            write(sheet, 0, "生产编号", "客户订单号", "零件名称", "数量", "未完成数量",
                    "要求交期", "工件尺寸");
            write(sheet, 1, "V-PROD-001", "V-CUSTOMER-001", "虚拟零件", 10, 8,
                    "2026-12-31 18:00", "small");
        });
        ParsedImport.File wipFile = parser.parse(ImportType.WIP_ORDER, wip, "template.xlsx", null);
        assertThat(wipFile.rows()).hasSize(1);
        assertThat(wipFile.rows().getFirst().valid()).isTrue();
        assertThat(wipFile.warnings())
                .noneMatch(message -> message.contains("厂家原生在制台账"));
    }

    private static byte[] write(java.util.function.Consumer<Workbook> writer) throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            writer.accept(workbook);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void write(Sheet sheet, int rowNumber, Object... values) {
        Row row = sheet.createRow(rowNumber);
        for (int c = 0; c < values.length; c++) {
            Object value = values[c];
            if (value == null) {
                continue;
            }
            var cell = row.createCell(c);
            if (value instanceof Number number) {
                cell.setCellValue(number.doubleValue());
            } else {
                cell.setCellValue(String.valueOf(value));
            }
        }
    }
}
