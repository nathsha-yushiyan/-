package com.machining.aps.importer;

import com.machining.aps.importer.ImportType.FieldSpec;
import com.machining.aps.importer.ParsedImport.Row;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.apache.poi.ss.usermodel.DateUtil;

/**
 * 单元格原值 → 业务类型的转换规则（整数、日期、布尔、尺寸规格、编码列表、长度上限、字段中文标签）。
 * 全部是无状态纯函数，转换失败统一抛 {@link IllegalArgumentException}，由行装配阶段收集为行错误。
 */
final class RowValueParser {

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-M-d"),
            DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("yyyy.M.d"),
            DateTimeFormatter.ofPattern("yyyy年M月d日")
    );

    private RowValueParser() {
    }

    static int integer(String value, String field) {
        try {
            BigDecimal decimal = new BigDecimal(value);
            return decimal.intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            String label = field.equals("seqNo") ? "工序序号必须是整数" : "必须是整数";
            throw new IllegalArgumentException(label);
        }
    }

    /** 支持 yyyyMMdd、Excel 日期序号、ISO 日期时间、yyyy-M-d（含 / . 中文年月日）；返回 ISO_LOCAL_DATE_TIME。 */
    static String parseDateTime(String value) {
        String original = value.trim();
        try {
            if (original.matches("^\\d{8}$")) {
                LocalDate date = LocalDate.parse(original, DateTimeFormatter.BASIC_ISO_DATE);
                return date.atTime(23, 59).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
            if (original.matches("^-?\\d+(?:\\.\\d+)?$")) {
                double serial = Double.parseDouble(original);
                if (!Double.isFinite(serial) || serial < 20_000 || serial > 80_000) {
                    throw new IllegalArgumentException("不是有效的 Excel 日期序号");
                }
                LocalDateTime dateTime = DateUtil.getLocalDateTime(serial);
                return dateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
            String normalized = original.replace(' ', 'T');
            try {
                return LocalDateTime.parse(normalized).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            } catch (DateTimeParseException ignored) {
                // Try date-only and Chinese formats below.
            }
            for (DateTimeFormatter formatter : DATE_FORMATS) {
                try {
                    LocalDate date = LocalDate.parse(original, formatter);
                    return date.atTime(23, 59).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
                } catch (DateTimeParseException ignored) {
                    // Try the next supported format.
                }
            }
            if (original.matches("^\\d{4}-\\d{1,2}-\\d{1,2}$")) {
                LocalDate date = LocalDate.parse(original, DateTimeFormatter.ofPattern("yyyy-M-d"));
                return date.atTime(23, 59).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
            throw new IllegalArgumentException("日期格式无法识别，建议 yyyy-MM-dd HH:mm 或 Excel 日期单元格");
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("日期无效");
        }
    }

    static Boolean parseBoolean(String value) {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
                .trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "是", "true", "1", "y", "yes", "齐套", "已就绪", "就绪" -> Boolean.TRUE;
            case "否", "false", "0", "n", "no", "未齐套", "未就绪" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException("请使用 是/否、true/false、1/0");
        };
    }

    static String normalizeSize(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "small", "小", "小型", "小件" -> "small";
            case "medium", "中", "中型", "中件" -> "medium";
            case "long", "大", "大型", "长", "长件", "大件" -> "long";
            default -> throw new IllegalArgumentException("尺寸必须是 small/medium/long 或 小/中/长");
        };
    }

    static List<String> splitCodes(String value) {
        List<String> codes = Arrays.stream(value.split("[,，;；、/|\\s]+"))
                .map(String::trim).filter(part -> !part.isEmpty()).distinct().toList();
        if (codes.isEmpty()) {
            throw new IllegalArgumentException("编码列表不能为空");
        }
        for (String code : codes) {
            if (code.length() > 32) {
                throw new IllegalArgumentException("关联编码不能超过 32 个字符：" + code);
            }
        }
        return codes;
    }

    static int maxLength(ImportType type, String field) {
        return switch (field) {
            case "code", "routeCode", "lineCode", "equipmentCode" -> 32;
            case "productionNo", "customerOrderNo" -> 64;
            case "productName", "drawingNo", "operationName" -> 128;
            case "name" -> type == ImportType.EQUIPMENT || type == ImportType.PERSON ? 64 : 128;
            case "machineGroup", "operationGroup", "skillLevel" -> 32;
            case "spec" -> 128;
            case "sizeCode" -> 16;
            default -> 128;
        };
    }

    static String label(ImportType type, String field) {
        FieldSpec spec = type.field(field);
        return spec == null ? field : spec.aliases().getFirst();
    }

    static String stringValue(Row row, String field) {
        Object value = row.normalized.get(field);
        return value == null ? null : String.valueOf(value);
    }
}
