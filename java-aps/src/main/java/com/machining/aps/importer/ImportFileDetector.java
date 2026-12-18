package com.machining.aps.importer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;

/**
 * 上传文件类型探测：按文件头魔数区分 XLS（OLE2 复合文档）与 ZIP 系（XLSX/XLSM），
 * 其余按 CSV 处理；并校验扩展名与实际内容一致，避免把伪装文件交给 POI 触发解析漏洞。
 * ZIP（OOXML）读取有条目数、单条目大小等防压缩炸弹限制。
 */
final class ImportFileDetector {

    record DetectedFile(String kind) {
    }

    static {
        ZipSecureFile.setMaxEntrySize(ImportLimits.MAX_ZIP_ENTRY_BYTES);
    }

    private ImportFileDetector() {
    }

    static DetectedFile detect(byte[] bytes, String filename) {
        String kind;
        if (startsWith(bytes, new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
                (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1})) {
            kind = "XLS";
        } else if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K'
                && bytes[2] == 3 && bytes[3] == 4) {
            kind = inspectZip(bytes);
        } else {
            kind = "CSV";
        }
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".xlsx") || lower.endsWith(".xlsm") || lower.endsWith(".xls")) {
            if ("CSV".equals(kind)) {
                throw ImportErrors.badRequest("文件扩展名是 Excel，但内容不是有效的 XLS/XLSX/XLSM（文件魔数不匹配）");
            }
        }
        if (lower.endsWith(".csv") && !"CSV".equals(kind)) {
            throw ImportErrors.badRequest("文件扩展名是 CSV，但内容是 Excel 二进制格式");
        }
        return new DetectedFile(kind);
    }

    private static String inspectZip(byte[] bytes) {
        boolean workbook = false;
        boolean macro = false;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > ImportLimits.MAX_ZIP_ENTRIES) {
                    throw ImportErrors.badRequest("OOXML 压缩包条目过多");
                }
                String name = entry.getName();
                if ("xl/workbook.xml".equals(name)) {
                    workbook = true;
                }
                if ("xl/vbaProject.bin".equals(name)) {
                    macro = true;
                }
                if ("[Content_Types].xml".equals(name)) {
                    StringBuilder text = new StringBuilder();
                    int total = 0;
                    int read;
                    while ((read = zip.read(buffer)) >= 0 && total < 131_072) {
                        int allowed = Math.min(read, 131_072 - total);
                        text.append(StandardCharsets.UTF_8.decode(ByteBuffer.wrap(buffer, 0, allowed)));
                        total += allowed;
                    }
                    if (text.toString().contains("macroEnabled")) {
                        macro = true;
                    }
                }
            }
        } catch (IOException exception) {
            throw ImportErrors.badRequest("OOXML 压缩包损坏或无法安全读取");
        }
        if (!workbook) {
            throw ImportErrors.badRequest("ZIP 中没有 xl/workbook.xml，不是受支持的 XLSX/XLSM 文件");
        }
        return macro ? "XLSM" : "XLSX";
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
