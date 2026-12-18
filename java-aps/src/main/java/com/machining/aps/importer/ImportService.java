package com.machining.aps.importer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.importer.ImportDtos.BatchDetail;
import com.machining.aps.importer.ImportDtos.BatchView;
import com.machining.aps.importer.ImportDtos.MappingView;
import com.machining.aps.importer.ImportDtos.PreviewResponse;
import com.machining.aps.importer.ImportDtos.RowView;
import com.machining.aps.importer.ImportRepository.Batch;
import com.machining.aps.importer.ImportRepository.Mapping;
import com.machining.aps.importer.ImportRepository.NewBatch;
import com.machining.aps.importer.ImportRepository.NewRow;
import com.machining.aps.importer.ImportRepository.Row;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ImportService {
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final SpreadsheetParser parser;
    private final ImportRepository repository;
    private final ObjectMapper objectMapper;
    private final BusinessClock clock;

    public ImportService(SpreadsheetParser parser, ImportRepository repository,
                         ObjectMapper objectMapper, BusinessClock clock) {
        this.parser = parser;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public PreviewResponse preview(MultipartFile file, String importType, String mappingJson) {
        ImportType type = ImportType.parse(importType);
        byte[] bytes = readUpload(file);
        JsonNode requestedMapping = parseMappingJson(mappingJson, type);
        ParsedImport.File parsed = parser.parse(type, bytes, file.getOriginalFilename(), requestedMapping);
        LocalDateTime now = clock.now();
        int failed = (int) parsed.rows().stream().filter(row -> !row.valid()).count();
        int valid = parsed.rows().size() - failed;
        String effectiveMapping = effectiveMappingJson(requestedMapping, parsed);
        String filename = safeFilename(file.getOriginalFilename());
        String sha256 = sha256(bytes);
        Long userId = CurrentUser.idOrNull();

        long batchId = repository.insertBatch(new NewBatch(type.name(), filename, sha256,
                parsed.fileKind(), effectiveMapping, parsed.rows().size(), valid, failed,
                failed == 0 ? null : failed + " 行未通过校验", userId, now));
        List<NewRow> newRows = parsed.rows().stream().map(row -> new NewRow(row.sheetName,
                row.rowNumber, toJson(row.raw), toJson(row.normalized), row.valid(),
                row.errorMessage(), row.action, row.entityKey)).toList();
        repository.insertRows(batchId, newRows);
        List<RowView> firstRows = repository.findRows(batchId, false, 50, 0).stream()
                .map(this::toRowView).toList();
        return new PreviewResponse(batchId, type.name(), filename, parsed.fileKind(), "PREVIEWED",
                parsed.rows().size(), valid, failed, 0, parsed.availableHeaders(),
                parsed.fieldSources(), parsed.warnings(), firstRows);
    }

    @Transactional(readOnly = true)
    public BatchDetail get(long id, boolean errorsOnly, int limit, int offset) {
        Batch batch = requireBatch(id);
        int safeLimit = Math.max(1, Math.min(20_000, limit));
        int safeOffset = Math.max(0, offset);
        List<RowView> rows = repository.findRows(id, errorsOnly, safeLimit, safeOffset).stream()
                .map(this::toRowView).toList();
        return new BatchDetail(toBatchView(batch), rows, safeOffset, safeLimit);
    }

    @Transactional(readOnly = true)
    public ErrorFile errorsCsv(long id) {
        requireBatch(id);
        List<List<?>> records = new ArrayList<>();
        records.add(List.of("工作表", "行号", "业务键", "错误", "原始数据JSON"));
        for (Row row : repository.findErrorRows(id)) {
            records.add(List.of(nullToEmpty(row.sheetName()), row.rowNumber(),
                    nullToEmpty(row.entityKey()), nullToEmpty(row.errorMessage()),
                    nullToEmpty(row.rawJson())));
        }
        return new ErrorFile("import-errors-" + id + ".csv", ImportCsv.create(records));
    }

    public String templateCsv(ImportType type) {
        List<List<?>> records = new ArrayList<>();
        records.add(type.templateHeaders());
        records.add(type.templateExample());
        return ImportCsv.create(records);
    }

    @Transactional(readOnly = true)
    public List<MappingView> mappings(String importType) {
        String type = importType == null || importType.isBlank() ? null : ImportType.parse(importType).name();
        return repository.findMappings(type).stream().map(this::toMappingView).toList();
    }

    @Transactional
    public MappingView saveMapping(ImportDtos.SaveMappingRequest request) {
        ImportType type = ImportType.parse(request.importType());
        JsonNode mapping = request.mappingJson();
        parser.validateMapping(type, mapping);
        String fingerprint = null;
        JsonNode headers = mapping.get("availableHeaders");
        if (headers != null && headers.isArray()) {
            List<String> values = new ArrayList<>();
            headers.forEach(node -> values.add(node.asText()));
            fingerprint = sha256(String.join("\n", values).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Long userId = CurrentUser.idOrNull();
        repository.saveMapping(type.name(), request.name().trim(), toJson(mapping), fingerprint, userId);
        Mapping saved = repository.findMapping(type.name(), request.name().trim());
        if (saved == null) {
            throw new IllegalStateException("Saved mapping could not be read");
        }
        return toMappingView(saved);
    }

    private Batch requireBatch(long id) {
        Batch batch = repository.findBatch(id);
        if (batch == null) {
            throw ImportErrors.notFound("导入批次不存在");
        }
        return batch;
    }

    private byte[] readUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ImportErrors.badRequest("请选择要上传的文件");
        }
        if (file.getSize() > SpreadsheetParser.MAX_FILE_BYTES) {
            throw ImportErrors.badRequest("文件不能超过 10MB");
        }
        try (InputStream input = file.getInputStream()) {
            byte[] bytes = input.readNBytes(SpreadsheetParser.MAX_FILE_BYTES + 1);
            if (bytes.length > SpreadsheetParser.MAX_FILE_BYTES) {
                throw ImportErrors.badRequest("文件不能超过 10MB");
            }
            return bytes;
        } catch (IOException exception) {
            throw ImportErrors.badRequest("读取上传文件失败");
        }
    }

    private JsonNode parseMappingJson(String mappingJson, ImportType type) {
        if (mappingJson == null || mappingJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(mappingJson);
            parser.validateMapping(type, node);
            return node;
        } catch (JsonProcessingException exception) {
            throw ImportErrors.badRequest("mappingJson 不是有效的 JSON");
        }
    }

    private String effectiveMappingJson(JsonNode requested, ParsedImport.File parsed) {
        ObjectNode root = objectMapper.createObjectNode();
        if (requested != null && requested.isObject()) {
            if (requested.has("headerRow")) {
                root.set("headerRow", requested.get("headerRow"));
            }
            if (requested.has("headerRows")) {
                root.set("headerRows", requested.get("headerRows"));
            }
        }
        ObjectNode fields = root.putObject("fields");
        parsed.fieldSources().forEach(fields::put);
        ArrayNode headers = root.putArray("availableHeaders");
        parsed.availableHeaders().forEach(headers::add);
        ArrayNode warnings = root.putArray("warnings");
        parsed.warnings().forEach(warnings::add);
        return toJson(root);
    }

    private BatchView toBatchView(Batch batch) {
        return new BatchView(batch.id(), batch.importType(), batch.originalFilename(),
                batch.fileSha256(), batch.fileKind(), batch.status(), batch.totalRows(),
                batch.validRows(), batch.failedRows(), batch.committedRows(), batch.errorMessage(),
                batch.previewedBy(), batch.committedBy(), batch.createdAt(), batch.previewedAt(),
                batch.committedAt(), readJsonTree(batch.mappingJson()));
    }

    private RowView toRowView(Row row) {
        Map<String, Object> normalized = readMap(row.normalizedJson());
        Object warningValue = normalized.remove("_warnings");
        List<String> warnings = new ArrayList<>();
        if (warningValue instanceof List<?> values) {
            values.forEach(value -> warnings.add(String.valueOf(value)));
        }
        return new RowView(row.id(), row.sheetName(), row.rowNumber(), row.valid(), row.committed(),
                row.action(), row.entityKey(), row.errorMessage(), warnings, normalized,
                readMap(row.rawJson()));
    }

    private MappingView toMappingView(Mapping mapping) {
        return new MappingView(mapping.id(), mapping.importType(), mapping.name(),
                readJsonTree(mapping.mappingJson()), mapping.headerFingerprint(), mapping.createdBy(),
                mapping.createdAt(), mapping.updatedAt());
    }

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored import JSON is invalid", exception);
        }
    }

    private JsonNode readJsonTree(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored mapping JSON is invalid", exception);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize import data", exception);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String safeFilename(String original) {
        if (original == null || original.isBlank()) {
            return "upload";
        }
        String normalized = original.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        if (slash >= 0) {
            normalized = normalized.substring(slash + 1);
        }
        normalized = normalized.replaceAll("[\\r\\n\\t\\p{Cntrl}]", "_").trim();
        if (normalized.isBlank()) {
            return "upload";
        }
        return normalized.length() <= 255 ? normalized : normalized.substring(normalized.length() - 255);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public record ErrorFile(String filename, String csv) {
    }
}
