package com.machining.aps.quality;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class QualityDtos {
    private QualityDtos() {
    }

    public record CreateInspectionRequest(
            Long orderId,
            @JsonAlias({"production_no", "productionNumber"}) String productionNo,
            @JsonAlias({"batchId", "productionLotId"}) Long lotId,
            @JsonAlias({"operationId", "operation_id"}) Long orderOperationId,
            @NotBlank @Size(max = 32)
            @JsonAlias({"type", "inspection_type"}) String inspectionType,
            @NotBlank @Size(max = 24)
            @JsonAlias({"conclusion", "inspectionResult"}) String result,
            @JsonAlias({"measuredValuesJson", "measurements"}) JsonNode measuredValues,
            @Size(max = 256)
            @JsonAlias({"reason", "scrapReason"}) String defectReason,
            @Size(max = 32) String disposition,
            @Size(max = 32)
            @JsonAlias({"inspector", "inspectorCode"}) String inspectorPersonCode,
            @JsonAlias({"inspectionTime", "inspected_at"}) LocalDateTime inspectedAt,
            @Size(max = 512)
            @JsonAlias({"remark"}) String note,
            LocalDateTime retentionUntil,
            Long outsourcingOrderId,
            @Size(max = 128) String drawingNo
    ) {
    }

    public record DispositionRequest(
            @NotBlank @Size(max = 32) String disposition,
            @Size(max = 512) String note,
            String expectedDisposition
    ) {
    }

    public record InspectionView(
            long id,
            String productionNo,
            String customerOrderNo,
            String productName,
            String drawingNo,
            long orderId,
            Long lotId,
            String lotNo,
            Long orderOperationId,
            Integer seqNo,
            String operationName,
            String inspectionType,
            String result,
            String measuredValuesJson,
            JsonNode measuredValues,
            String defectReason,
            String disposition,
            String inspectorPersonCode,
            String inspectorName,
            LocalDateTime inspectedAt,
            String note,
            LocalDateTime retentionUntil,
            Long createdBy,
            String createdByName,
            LocalDateTime createdAt,
            int attachmentCount
    ) {
    }

    public record AttachmentMetadataView(
            long id,
            Long inspectionId,
            String originalName,
            String contentType,
            long fileSize,
            String sha256,
            LocalDateTime retentionUntil,
            Long uploadedBy,
            String uploadedByName,
            LocalDateTime createdAt
    ) {
    }

    public record AttachmentContent(
            long id,
            String originalName,
            String contentType,
            byte[] content
    ) {
    }

    public record OrderOption(
            long id,
            String productionNo,
            String customerOrderNo,
            String productName,
            String lineCode,
            String status
    ) {
    }

    public record LotOption(long id, String lotNo, int qty, String status) {
    }

    public record OperationOption(
            long id,
            int seqNo,
            String operationName,
            String operationGroup,
            boolean firstArticleRequired,
            boolean inspectionRequired,
            String executionMode,
            String status
    ) {
    }

    public record PersonOption(String code, String name, String groupCode) {
    }

    public record OrderContext(
            OrderOption order,
            List<LotOption> lots,
            List<OperationOption> operations
    ) {
    }
}
