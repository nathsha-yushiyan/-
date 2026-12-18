package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.machining.aps.importer.ImportType.FieldSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 前端可选提交的 mappingJson：字段名 → 表头来源（字符串或字符串数组），
 * 另支持 headerRow（表头在第几行，1 开始）与 headerRows（多行表头合并时的表头行数 1-5）。
 *
 * <p>兼容两种写法：{@code {"fields":{"productName":"产品名称"}}}（推荐），
 * 或直接写 {@code {"产品名称":"productName"}}（表头→字段的快捷反向写法）。
 */
record MappingConfig(Map<String, List<String>> sources, Integer headerRow, int headerRows) {

    private static final Set<String> RESERVED_KEYS =
            Set.of("headerRow", "headerRows", "availableHeaders", "warnings",
                    "desensitize", "native", "nativeLayout");

    static MappingConfig parse(JsonNode root, ImportType type) {
        Map<String, List<String>> sources = new LinkedHashMap<>();
        if (root == null || root.isNull()) {
            return new MappingConfig(sources, null, 0);
        }
        if (!root.isObject()) {
            throw ImportErrors.badRequest("mappingJson 必须是 JSON 对象");
        }
        JsonNode fields = root.has("fields") ? root.get("fields") : root.get("fieldSources");
        if (fields != null && !fields.isNull()) {
            if (!fields.isObject()) {
                throw ImportErrors.badRequest("mappingJson.fields 必须是对象");
            }
            readFieldMappings(fields, type, sources, false);
        } else {
            readFieldMappings(root, type, sources, true);
        }
        Integer headerRow = optionalInt(root, "headerRow");
        Integer headerRows = optionalInt(root, "headerRows");
        if (headerRow != null && headerRow < 1) {
            throw ImportErrors.badRequest("headerRow 必须从 1 开始");
        }
        if (headerRows != null && (headerRows < 1 || headerRows > 5)) {
            throw ImportErrors.badRequest("headerRows 必须在 1 到 5 之间");
        }
        return new MappingConfig(sources, headerRow, headerRows == null ? 0 : headerRows);
    }

    private static void readFieldMappings(JsonNode node, ImportType type,
                                          Map<String, List<String>> sources, boolean direct) {
        node.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (RESERVED_KEYS.contains(key)) {
                return;
            }
            String target = key;
            String source = null;
            FieldSpec directTarget = type.field(target);
            if (directTarget == null) {
                if (direct && entry.getValue().isTextual() && type.field(entry.getValue().asText()) != null) {
                    target = entry.getValue().asText();
                    source = key;
                } else if (!direct) {
                    throw ImportErrors.badRequest("mappingJson 含未知字段：" + key);
                } else {
                    return;
                }
            }
            JsonNode value = entry.getValue();
            List<String> values = new ArrayList<>();
            if (source != null) {
                values.add(source);
            } else if (value.isArray()) {
                for (JsonNode item : value) {
                    if (!item.isTextual()) {
                        throw ImportErrors.badRequest("字段映射必须是表头字符串或字符串数组：" + target);
                    }
                    values.add(item.asText());
                }
            } else if (value.isTextual()) {
                values.add(value.asText());
            } else {
                throw ImportErrors.badRequest("字段映射必须是表头字符串或字符串数组：" + target);
            }
            if (!values.isEmpty()) {
                sources.put(target, values);
            }
        });
    }

    private static Integer optionalInt(JsonNode root, String name) {
        JsonNode node = root.get(name);
        return node == null || node.isNull() ? null : node.asInt();
    }
}
