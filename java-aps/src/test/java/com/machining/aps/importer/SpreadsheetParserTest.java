package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.common.ApiException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpreadsheetParserTest {
    private final SpreadsheetParser parser = new SpreadsheetParser();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesXlsWithMergedLineCellsEvenWhenExtensionIsUnknown() throws Exception {
        byte[] xls = workbook(true, sheet -> {
            writeRow(sheet, 0, "设备编码", "设备名称", "设备组", "最大尺寸", "产线编码");
            writeRow(sheet, 1, "V-XLS-01", "虚拟设备一", "V-CNC", "small", "V-LINE-01");
            writeRow(sheet, 2, "V-XLS-02", "虚拟设备二", "V-CNC", "medium", null);
            sheet.addMergedRegion(new CellRangeAddress(1, 2, 4, 4));
        });

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT, xls, "renamed.dat", null);

        assertThat(parsed.fileKind()).isEqualTo("XLS");
        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows()).allMatch(row -> row.valid());
        assertThat(parsed.rows().get(1).normalized.get("lineCodes")).isEqualTo(List.of("V-LINE-01"));
    }

    @Test
    void parsesXlsxAndRejectsIllegalExcelDateNumber() throws Exception {
        byte[] xlsx = workbook(false, sheet -> {
            writeRow(sheet, 0, "生产编号", "客户订单号", "零件名称", "数量", "未完成数量",
                    "要求交期", "工件尺寸", "工艺路线");
            writeRow(sheet, 1, "V-PROD-X1", "V-CUST-X1", "虚拟零件", 10, 8,
                    "2026-12-31", "small", "V-ROUTE-01");
            var dueCell = sheet.getRow(1).getCell(5);
            var dateStyle = sheet.getWorkbook().createCellStyle();
            dateStyle.setDataFormat(sheet.getWorkbook().getCreationHelper()
                    .createDataFormat().getFormat("yyyy-mm-dd"));
            dueCell.setCellValue(DateUtil.getExcelDate(java.time.LocalDate.of(2026, 12, 31)));
            dueCell.setCellStyle(dateStyle);
            writeRow(sheet, 2, "V-PROD-X2", "V-CUST-X2", "虚拟零件", 5, 2,
                    999_999_999, "small", "V-ROUTE-01");
        });

        ParsedImport.File parsed = parser.parse(ImportType.WIP_ORDER, xlsx, "virtual.xlsx", null);

        assertThat(parsed.fileKind()).isEqualTo("XLSX");
        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows().get(0).valid()).isTrue();
        assertThat(parsed.rows().get(0).normalized.get("qty")).isEqualTo(10);
        assertThat(parsed.rows().get(0).normalized.get("dueAt")).isEqualTo("2026-12-31T23:59:00");
        assertThat(parsed.rows().get(1).valid()).isFalse();
        assertThat(parsed.rows().get(1).errorMessage()).contains("要求交期");
    }

    @Test
    void parsesMacroEnabledOOXMLAsXlsm() throws Exception {
        byte[] xlsx = workbook(false, sheet -> {
            writeRow(sheet, 0, "设备编码", "设备名称", "设备组");
            writeRow(sheet, 1, "V-XLSM-01", "虚拟宏工作簿设备", "V-CNC");
        });
        byte[] xlsm = asMacroEnabledPackage(xlsx);

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT, xlsm, "virtual.xlsm", null);

        assertThat(parsed.fileKind()).isEqualTo("XLSM");
        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().getFirst().valid()).isTrue();
    }

    @Test
    void usesCachedFormulaResultWithoutEvaluatingFormula() throws Exception {
        byte[] xlsx = workbook(false, sheet -> {
            writeRow(sheet, 0, "设备编码", "设备名称", "设备组");
            writeRow(sheet, 1, "V-PLACEHOLDER", "虚拟公式设备", "V-CNC");
            XSSFCell code = (XSSFCell) sheet.getRow(1).getCell(0);
            code.setCellFormula("CONCATENATE(\"A\",\"B\")");
            code.getCTCell().setT(STCellType.STR);
            code.getCTCell().setV("V-CACHED-01");
        });

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT, xlsx, "formula.xlsx", null);

        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().getFirst().valid()).isTrue();
        assertThat(parsed.rows().getFirst().normalized.get("code")).isEqualTo("V-CACHED-01");
    }

    @Test
    void rejectsTextDisguisedAsXlsx() {
        byte[] fake = "这不是 OOXML 文件".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(ImportType.EQUIPMENT, fake, "fake.xlsx", null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("文件魔数不匹配");
    }

    @Test
    void missingRequiredColumnsMakesRowsInvalidInsteadOfInventingMappings() {
        String csv = "设备名称\n虚拟设备\n";

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT,
                csv.getBytes(StandardCharsets.UTF_8), "missing.csv", null);

        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().getFirst().valid()).isFalse();
        assertThat(parsed.rows().getFirst().errorMessage())
                .contains("缺少必填列：设备编码")
                .contains("缺少必填列：设备组");
    }

    @Test
    void configurableMappingAndUnknownColumnsAreRetained() throws Exception {
        String csv = "资产代号,设备称呼,设备组别,车间备注\n"
                + "V-MAP-01,虚拟映射设备,V-CNC,这是未识别但必须保留的备注\n";
        JsonNode mapping = objectMapper.readTree("""
                {"fields":{"code":"资产代号","name":"设备称呼","machineGroup":"设备组别"}}
                """);

        ParsedImport.File parsed = parser.parse(ImportType.EQUIPMENT,
                csv.getBytes(StandardCharsets.UTF_8), "mapped.csv", mapping);

        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().getFirst().valid()).isTrue();
        assertThat(parsed.rows().getFirst().normalized.get("code")).isEqualTo("V-MAP-01");
        assertThat(parsed.rows().getFirst().raw).containsEntry("车间备注", "这是未识别但必须保留的备注");
        assertThat(parsed.warnings()).anyMatch(message -> message.contains("车间备注"));
    }

    @Test
    void duplicateProductionNumbersInvalidateAllOccurrences() {
        String csv = String.join("\n",
                "生产编号,客户订单号,零件名称,数量,要求交期,工件尺寸,工艺路线",
                "V-DUP-01,V-CUST-01,虚拟零件,10,2026-12-31,small,V-ROUTE-01",
                "V-DUP-01,V-CUST-02,虚拟零件,12,2026-12-31,small,V-ROUTE-01") + "\n";

        ParsedImport.File parsed = parser.parse(ImportType.WIP_ORDER,
                csv.getBytes(StandardCharsets.UTF_8), "duplicate.csv", null);

        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows()).allSatisfy(row -> {
            assertThat(row.valid()).isFalse();
            assertThat(row.errorMessage()).contains("文件内业务键重复");
        });
    }

    @Test
    void invalidNumericDateIsRejectedWithRowError() {
        String csv = "生产编号,客户订单号,零件名称,数量,要求交期,工件尺寸\n"
                + "V-DATE-01,V-CUST-D,虚拟零件,10,not-a-date,small\n";

        ParsedImport.File parsed = parser.parse(ImportType.WIP_ORDER,
                csv.getBytes(StandardCharsets.UTF_8), "bad-date.csv", null);

        assertThat(parsed.rows().getFirst().valid()).isFalse();
        assertThat(parsed.rows().getFirst().errorMessage()).contains("要求交期");
    }

    @Test
    void expandsRepeatedHorizontalRouteBlocksWithTwoRowHeader() throws Exception {
        String csv = String.join("\n",
                "路线信息,第一工序,,,,第二工序,,,",
                "工艺路线,加工机台,加工工序内容,首件调试（准备工时）,单件加工时间,"
                        + "加工机台,加工工序内容,首件调试（准备工时）,单件加工时间",
                "V-ROUTE-H,V-EQ-01,虚拟车削,30,2.5,V-EQ-02,虚拟铣削,45,4") + "\n";

        ParsedImport.File parsed = parser.parse(ImportType.ROUTE_HOURS,
                csv.getBytes(StandardCharsets.UTF_8), "route-horizontal.csv", null);

        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows()).allMatch(row -> row.valid());
        assertThat(parsed.rows().get(0).normalized.get("seqNo")).isEqualTo(1);
        assertThat(parsed.rows().get(0).normalized.get("operationName")).isEqualTo("虚拟车削");
        assertThat(parsed.rows().get(0).normalized.get("setupMinutes")).isEqualTo(30.0d);
        assertThat(parsed.rows().get(0).normalized.get("unitMinutes")).isEqualTo(2.5d);
        assertThat(parsed.rows().get(1).normalized.get("seqNo")).isEqualTo(2);
        assertThat(parsed.rows().get(1).normalized.get("operationName")).isEqualTo("虚拟铣削");
        assertThat(parsed.rows().get(1).normalized.get("unitMinutes")).isEqualTo(4.0d);
        assertThat(parsed.availableHeaders()).anyMatch(header -> header.contains("第一工序 / 加工机台"));
    }

    @Test
    void distinguishesMissingEquipmentColumnFromExplicitlyBlankEquipmentCell() {
        String headers = "工艺路线,工序序号,工序名称,工序组,首件调试（准备工时）,单件加工时间";
        String withoutColumn = headers + "\nV-ROUTE-BLANK,1,虚拟工序,V-CNC,0,2\n";
        String withBlankCell = headers + ",加工机台\nV-ROUTE-BLANK,1,虚拟工序,V-CNC,0,2,\n";

        ParsedImport.File missing = parser.parse(ImportType.ROUTE_HOURS,
                withoutColumn.getBytes(StandardCharsets.UTF_8), "missing-equipment.csv", null);
        ParsedImport.File blank = parser.parse(ImportType.ROUTE_HOURS,
                withBlankCell.getBytes(StandardCharsets.UTF_8), "blank-equipment.csv", null);

        assertThat(missing.rows().getFirst().valid()).isTrue();
        assertThat(missing.rows().getFirst().normalized).doesNotContainKey("equipmentCode");
        assertThat(blank.rows().getFirst().valid()).isTrue();
        assertThat(blank.rows().getFirst().normalized).containsEntry("equipmentCode", "");
    }

    @Test
    void everyTemplateExampleMatchesItsHeaderWidth() {
        for (ImportType type : ImportType.values()) {
            assertThat(type.templateExample())
                    .as(type.name())
                    .hasSameSizeAs(type.templateHeaders());
        }
    }

    @Test
    void rejectsMoreThan20000Rows() {
        StringBuilder csv = new StringBuilder("人员编号,人员姓名\n");
        for (int i = 0; i < 20_001; i++) {
            csv.append("V-P-").append(i).append(",虚拟人员").append(i).append('\n');
        }

        assertThatThrownBy(() -> parser.parse(ImportType.PERSON,
                csv.toString().getBytes(StandardCharsets.UTF_8), "too-many.csv", null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("20000");
    }

    private ParsedImport.File parse(ImportType type, byte[] bytes, String filename, JsonNode mapping) {
        return parser.parse(type, bytes, filename, mapping);
    }

    private static byte[] workbook(boolean xls, java.util.function.Consumer<Sheet> writer) throws Exception {
        try (Workbook workbook = xls ? new HSSFWorkbook() : new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("虚拟数据");
            writer.accept(sheet);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void writeRow(Sheet sheet, int rowNumber, Object... values) {
        var row = sheet.createRow(rowNumber);
        for (int c = 0; c < values.length; c++) {
            Object value = values[c];
            if (value == null) continue;
            var cell = row.createCell(c);
            if (value instanceof Number number) {
                cell.setCellValue(number.doubleValue());
            } else {
                cell.setCellValue(String.valueOf(value));
            }
        }
    }

    private static byte[] asMacroEnabledPackage(byte[] xlsx) throws Exception {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(xlsx));
             ZipOutputStream output = new ZipOutputStream(result)) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = input.getNextEntry()) != null) {
                ByteArrayOutputStream entryBytes = new ByteArrayOutputStream();
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    entryBytes.write(buffer, 0, read);
                }
                byte[] data = entryBytes.toByteArray();
                if ("[Content_Types].xml".equals(entry.getName())) {
                    String xml = new String(data, StandardCharsets.UTF_8)
                            .replace("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                                    "application/vnd.ms-excel.sheet.macroEnabled.main+xml");
                    data = xml.getBytes(StandardCharsets.UTF_8);
                }
                output.putNextEntry(new ZipEntry(entry.getName()));
                output.write(data);
                output.closeEntry();
            }
        }
        return result.toByteArray();
    }
}
