package com.machining.aps.importer;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 厂家原表常见脏数据：纯样式空列让 getLastCellNum 达到上万列，幽灵合并区域延伸到 512 列之外。
 * 读表器应按真实非空内容截断，而不是直接拒绝。
 */
class WorkbookSheetReaderTest {

    @Test
    void trimsPhantomTrailingBlankColumnsBeyondLimit() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("姓名");
            header.createCell(1).setCellValue("技能");
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("张三");
            data.createCell(1).setCellValue("高级");
            // 在第 1000 列制造一个纯空白单元格（厂家原表的“样式幽灵列”）
            data.createCell(1000);
            header.createCell(1000);
            bytes = toBytes(workbook);
        }

        List<WorkbookSheetReader.SheetData> sheets = WorkbookSheetReader.read(bytes, "XLSX");

        assertThat(sheets).hasSize(1);
        assertThat(sheets.getFirst().rows().get(1)).hasSize(2);
        assertThat(sheets.getFirst().rows().get(1).get(0).text()).isEqualTo("张三");
    }

    @Test
    void ignoresPhantomMergedRegionsBeyondContent() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("部门");
            header.createCell(1).setCellValue("姓名");
            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("一车间");
            r1.createCell(1).setCellValue("张三");
            Row r2 = sheet.createRow(2);
            r2.createCell(1).setCellValue("李四");
            // 真实的纵向合并部门
            sheet.addMergedRegion(new CellRangeAddress(1, 2, 0, 0));
            // 幽灵区域（纯样式）延伸到 512 列之外
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 800, 900));
            bytes = toBytes(workbook);
        }

        assertThatCode(() -> WorkbookSheetReader.read(bytes, "XLSX"))
                .doesNotThrowAnyException();
        List<WorkbookSheetReader.SheetData> sheets = WorkbookSheetReader.read(bytes, "XLSX");
        // 合并填充：第二行也拿到部门值
        assertThat(sheets.getFirst().rows().get(2).get(0).text()).isEqualTo("一车间");
    }

    private static byte[] toBytes(XSSFWorkbook workbook) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        workbook.write(output);
        return output.toByteArray();
    }
}
