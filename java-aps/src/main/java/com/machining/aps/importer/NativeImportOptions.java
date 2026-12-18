package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 厂家原生表格直导的可选项，从 mappingJson 顶层读取（与 fields 映射并列）：
 * <ul>
 *   <li>{@code "nativeLayout":"off"}：关闭原生识别，强制走通用表头装配；</li>
 *   <li>{@code "desensitize":true}：脱敏（人员姓名只留姓氏、质量编号掩码），客户编号保留；</li>
 *   <li>{@code "native":{"defaultLineCode":"..."}}：定额卡等没有产线列的表给新路线统一指定产线；</li>
 *   <li>{@code "native":{"lineCodeMap":{"精工车间":"L01"}}}：把车间名映射为系统产线编码；</li>
 *   <li>{@code "native":{"personCodePrefix":"P"}}：人员编号生成前缀。</li>
 * </ul>
 */
record NativeImportOptions(boolean enabled, boolean desensitize, String defaultLineCode,
                           Map<String, String> lineCodeMap, String personCodePrefix) {

    static NativeImportOptions parse(JsonNode root) {
        if (root == null || root.isNull()) {
            return new NativeImportOptions(true, false, null, Map.of(), "P");
        }
        boolean enabled = !"off".equalsIgnoreCase(text(root, "nativeLayout", "auto"));
        boolean desensitize = root.path("desensitize").asBoolean(false);
        JsonNode nested = root.get("native");
        String defaultLineCode = null;
        String personCodePrefix = "P";
        Map<String, String> lineCodeMap = new LinkedHashMap<>();
        if (nested != null && nested.isObject()) {
            defaultLineCode = blankToNull(nested.path("defaultLineCode").asText(null));
            String prefix = blankToNull(nested.path("personCodePrefix").asText(null));
            if (prefix != null) {
                personCodePrefix = prefix.trim();
            }
            JsonNode map = nested.get("lineCodeMap");
            if (map != null && map.isObject()) {
                map.fields().forEachRemaining(entry -> {
                    String value = blankToNull(entry.getValue().asText(null));
                    if (value != null) {
                        lineCodeMap.put(entry.getKey().replaceAll("\\s+", ""), value.trim());
                    }
                });
            }
        }
        return new NativeImportOptions(enabled, desensitize, defaultLineCode,
                Map.copyOf(lineCodeMap), personCodePrefix);
    }

    String lineCodeFor(String workshop) {
        String cleaned = workshop == null ? "" : workshop.replaceAll("\\s+", "");
        String mapped = lineCodeMap.get(cleaned);
        return mapped != null ? mapped : cleaned;
    }

    private static String text(JsonNode root, String key, String fallback) {
        String value = blankToNull(root.path(key).asText(null));
        return value == null ? fallback : value;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
