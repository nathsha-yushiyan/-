package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public final class ImportDtos {
    private ImportDtos() {
    }

    public record RowView(
            Long id,
            String sheetName,
            int rowNumber,
            boolean valid,
            boolean committed,
            String action,
            String entityKey,
            String errorMessage,
            List<String> warnings,
            Map<String, Object> normalized,
            Map<String, Object> raw
    ) {
    }

    public record PreviewResponse(
            long batchId,
            String importType,
            String originalFilename,
            String fileKind,
            String status,
            int totalRows,
            int validRows,
            int failedRows,
            int committedRows,
            List<String> availableHeaders,
            Map<String, String> fieldSources,
            List<String> warnings,
            List<RowView> rows
    ) {
    }

    public record BatchView(
            long id,
            String importType,
            String originalFilename,
            String fileSha256,
            String fileKind,
            String status,
            int totalRows,
            int validRows,
            int failedRows,
            int committedRows,
            String errorMessage,
            Long previewedBy,
            Long committedBy,
            LocalDateTime createdAt,
            LocalDateTime previewedAt,
            LocalDateTime committedAt,
            JsonNode mapping
    ) {
    }

    public record BatchDetail(
            BatchView batch,
            List<RowView> rows,
            int offset,
            int limit
    ) {
    }

    public record CommitResponse(
            long batchId,
            String status,
            int committedRows,
            boolean idempotent
    ) {
    }

    public record MappingView(
            long id,
            String importType,
            String name,
            JsonNode mappingJson,
            String headerFingerprint,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record SaveMappingRequest(
            @NotBlank(message = "请选择导入类型") String importType,
            @NotBlank(message = "请填写映射名称")
            @Size(max = 128, message = "映射名称不能超过 128 个字符") String name,
            @NotNull(message = "映射内容不能为空") JsonNode mappingJson
    ) {
    }
}
