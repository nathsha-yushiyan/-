package com.machining.aps.quality;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.quality.QualityDtos.AttachmentContent;
import com.machining.aps.quality.QualityDtos.AttachmentMetadataView;
import com.machining.aps.quality.QualityDtos.CreateInspectionRequest;
import com.machining.aps.quality.QualityDtos.DispositionRequest;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.QualityDtos.LotOption;
import com.machining.aps.quality.QualityDtos.OperationOption;
import com.machining.aps.quality.QualityDtos.OrderContext;
import com.machining.aps.quality.QualityDtos.OrderOption;
import com.machining.aps.quality.QualityDtos.PersonOption;
import com.machining.aps.quality.QualityMapper.InspectionRow;
import com.machining.aps.quality.QualityMapper.LotOperationRow;
import com.machining.aps.quality.QualityMapper.LotRow;
import com.machining.aps.quality.QualityMapper.OperationRow;
import com.machining.aps.quality.QualityOrderAccess.OrderScope;
import com.machining.aps.settings.SettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class QualityService {
    public static final String TYPE_IQC = "IQC";
    public static final String TYPE_FIRST_ARTICLE = "FIRST_ARTICLE";
    public static final String TYPE_SELF = "SELF";
    public static final String TYPE_FINAL = "FINAL";
    public static final String TYPE_OUTSOURCING_RETURN = "OUTSOURCING_RETURN";

    private static final Set<String> INSPECTION_TYPES = Set.of(
            TYPE_IQC, TYPE_FIRST_ARTICLE, TYPE_SELF, TYPE_FINAL, TYPE_OUTSOURCING_RETURN);
    private static final Set<String> RESULTS = Set.of(
            "PASS", "FAIL", "PENDING", "CONDITIONAL_PASS", "ACCEPT", "REJECT", "OK", "NG");
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "application/pdf", "image/jpeg", "image/png", "image/webp",
            "text/plain", "text/csv", "application/json");
    private static final Set<String> DANGEROUS_EXTENSIONS = Set.of(
            ".exe", ".bat", ".cmd", ".com", ".msi", ".dll", ".jar", ".sh",
            ".js", ".html", ".htm", ".svg", ".php", ".jsp", ".asp", ".aspx");
    private static final int MAX_MEASURED_JSON_CHARS = 32_768;
    private static final int MAX_FILENAME_CHARS = 180;

    private final QualityMapper mapper;
    private final QualityOrderAccess orderAccess;
    private final SettingsService settingsService;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ReworkService reworkService;
    private final long maxAttachmentBytes;

    public QualityService(QualityMapper mapper, QualityOrderAccess orderAccess,
                          SettingsService settingsService, BusinessClock clock,
                          AuditService auditService, ObjectMapper objectMapper,
                          ReworkService reworkService,
                          @org.springframework.beans.factory.annotation.Value(
                                  "${app.quality.max-attachment-bytes:10485760}")
                          long maxAttachmentBytes) {
        this.mapper = mapper;
        this.orderAccess = orderAccess;
        this.settingsService = settingsService;
        this.clock = clock;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.reworkService = reworkService;
        this.maxAttachmentBytes = Math.max(1, maxAttachmentBytes);
    }

    public List<OrderOption> orders(String keyword, int limit) {
        AppUserDetails user = orderAccess.requireUser();
        int safeLimit = Math.max(1, Math.min(limit, 200));
        String normalizedKeyword = QualityOrderAccess.trimToNull(keyword);
        List<OrderOption> orders = mapper.searchOrders(normalizedKeyword, safeLimit);
        if ("ALL".equals(user.dataScope())) {
            return orders;
        }
        return orders.stream()
                .filter(order -> canAccessLine(user, order.lineCode()))
                .toList();
    }

    public OrderContext context(long orderId) {
        OrderScope order = orderAccess.requireAccessibleOrder(orderId);
        OrderOption option = mapper.selectOrderOption(order.id());
        if (option == null) {
            throw ApiException.notFound("订单不存在");
        }
        List<LotOption> lots = mapper.selectLots(orderId);
        List<OperationOption> operations = mapper.selectOperations(orderId);
        return new OrderContext(option, lots, operations);
    }

    public List<PersonOption> people(int limit) {
        orderAccess.requireUser();
        return mapper.selectPeople(Math.max(1, Math.min(limit, 500)));
    }

    public List<InspectionView> inspections(Long orderId, Long lotId, Long operationId,
                                            String inspectionType, String result,
                                            String productionNo, int limit) {
        if (orderId != null) {
            orderAccess.requireAccessibleOrder(orderId);
        }
        String type = normalizeOptional(inspectionType);
        String normalizedResult = normalizeOptional(result);
        if (type != null && !INSPECTION_TYPES.contains(type)) {
            throw ApiException.badRequest("不支持的检验类型：" + type);
        }
        if (normalizedResult != null && !RESULTS.contains(normalizedResult)) {
            throw ApiException.badRequest("不支持的检验结论：" + normalizedResult);
        }
        List<InspectionRow> rows = mapper.searchInspections(orderId, lotId, operationId, type,
                normalizedResult, QualityOrderAccess.trimToNull(productionNo), null,
                0, Math.max(1, Math.min(limit, 500)));
        Set<Long> accessibleOrderIds = orderAccess.accessibleOrderIds(
                rows.stream().map(InspectionRow::orderId).toList());
        return rows.stream()
                .filter(row -> accessibleOrderIds.contains(row.orderId()))
                .map(this::toView)
                .toList();
    }

    /**
     * 分页查询检验记录（架构优化 #4）。数据权限在 SQL 层通过产线集合过滤，
     * 保证 total 与当前页一致；ALL 范围不加条件，SELF 范围查不到任何产线数据。
     */
    public com.machining.aps.common.PageResponse<InspectionView> pageInspections(
            Long orderId, Long lotId, Long operationId,
            String inspectionType, String result, String productionNo,
            int page, int size) {
        if (orderId != null) {
            orderAccess.requireAccessibleOrder(orderId);
        }
        String type = normalizeOptional(inspectionType);
        String normalizedResult = normalizeOptional(result);
        if (type != null && !INSPECTION_TYPES.contains(type)) {
            throw ApiException.badRequest("不支持的检验类型：" + type);
        }
        if (normalizedResult != null && !RESULTS.contains(normalizedResult)) {
            throw ApiException.badRequest("不支持的检验结论：" + normalizedResult);
        }
        String productionNoFilter = QualityOrderAccess.trimToNull(productionNo);
        java.util.Collection<String> lineCodes = currentLineScope();
        long total = mapper.countInspections(orderId, lotId, operationId, type,
                normalizedResult, productionNoFilter, lineCodes);
        List<InspectionView> items = mapper.searchInspections(orderId, lotId, operationId, type,
                        normalizedResult, productionNoFilter, lineCodes,
                        com.machining.aps.common.PageRequests.offset(page, size), size).stream()
                .map(this::toView)
                .toList();
        return com.machining.aps.common.PageResponse.of(items, total, page, size);
    }

    private java.util.Collection<String> currentLineScope() {
        AppUserDetails user = orderAccess.requireUser();
        return switch (user.dataScope()) {
            // null 表示不加产线条件（ALL）；空集合表示一条都看不到（SELF）。
            case "ALL" -> null;
            case "SELF" -> List.of();
            default -> user.lineCodes();
        };
    }

    public InspectionView inspection(long id) {
        InspectionRow row = mapper.selectInspection(id);
        if (row == null) {
            throw ApiException.notFound("检验记录不存在");
        }
        orderAccess.requireAccessibleOrder(row.orderId());
        return toView(row);
    }

    @Transactional
    public InspectionView createInspection(CreateInspectionRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        String type = requireType(request.inspectionType());
        String result = requireResult(request.result());
        String disposition = normalizeOptional(request.disposition());
        if (disposition != null && !user.hasPermission("quality:disposition")) {
            throw ApiException.forbidden("QUALITY_DISPOSITION_REQUIRED",
                    "最终放行、让步、报废、返工等质量处置需要 quality:disposition 权限");
        }

        OrderScope order = orderAccess.resolveAccessibleOrder(request.orderId(), request.productionNo());
        Long lotId = request.lotId();
        Long operationId = request.orderOperationId();

        if (operationId != null && lotId == null) {
            if (mapper.countLots(order.id()) == 1) {
                lotId = mapper.selectLots(order.id()).getFirst().id();
            } else if (mapper.countLots(order.id()) > 1) {
                throw ApiException.badRequest("订单存在多个批次，选择工序时必须同时选择批次");
            }
        }
        if (lotId != null) {
            LotRow lot = mapper.findLot(order.id(), lotId);
            if (lot == null) {
                throw ApiException.badRequest("批次不存在或不属于该订单");
            }
        }
        OperationRow operation = null;
        if (operationId != null) {
            operation = mapper.findOperation(order.id(), operationId);
            if (operation == null) {
                throw ApiException.badRequest("订单工序不存在或不属于该订单");
            }
        }
        if (requiresLotAndOperation(type)) {
            if (operationId == null) {
                throw ApiException.badRequest("该检验类型必须关联订单工序");
            }
            if (lotId == null) {
                throw ApiException.badRequest("该检验类型必须关联生产批次");
            }
        }
        LotOperationRow lotOperation = null;
        if (lotId != null && operationId != null) {
            lotOperation = mapper.findLotOperation(order.id(), lotId, operationId);
            if (lotOperation == null) {
                throw ApiException.badRequest("批次与订单工序不匹配，不能伪造检验归属");
            }
        }

        if (TYPE_OUTSOURCING_RETURN.equals(type) && request.outsourcingOrderId() == null) {
            throw ApiException.badRequest("回厂复检必须关联已返厂的外协单");
        }
        if (request.outsourcingOrderId() != null) {
            if (lotId == null || operationId == null
                    || mapper.countOutsourcingRelation(request.outsourcingOrderId(), order.id(),
                    lotId, operationId) == 0) {
                throw ApiException.badRequest("外协单不存在、尚未返厂，或与订单/批次/工序不匹配");
            }
        }

        String inspectorCode = QualityOrderAccess.trimToNull(request.inspectorPersonCode());
        if (inspectorCode != null && mapper.countActivePerson(inspectorCode) == 0) {
            throw ApiException.badRequest("检验人员不存在或已停用");
        }
        LocalDateTime now = clock.now();
        LocalDateTime inspectedAt = request.inspectedAt() == null ? now : request.inspectedAt();
        LocalDateTime retentionUntil = retentionUntil(now, request.retentionUntil());
        String measuredJson = normalizeMeasuredValues(request.measuredValues(), request.drawingNo());
        String defectReason = QualityOrderAccess.trimToNull(request.defectReason());
        String note = QualityOrderAccess.trimToNull(request.note());

        mapper.insertInspection(order.productionNo(), order.id(), lotId, operationId,
                TYPE_OUTSOURCING_RETURN.equals(type) ? request.outsourcingOrderId() : null,
                type, result, measuredJson, defectReason, disposition, inspectorCode,
                inspectedAt, note, retentionUntil, user.id());
        long inspectionId = mapper.lastInsertId();

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", order.id());
        detail.put("productionNo", order.productionNo());
        detail.put("lotId", lotId);
        detail.put("orderOperationId", operationId);
        detail.put("lotOperationId", lotOperation == null ? null : lotOperation.id());
        detail.put("inspectionType", type);
        detail.put("result", result);
        detail.put("disposition", disposition);
        detail.put("outsourcingOrderId", request.outsourcingOrderId());
        auditService.record("QUALITY_INSPECTION_CREATED", "INSPECTION_RECORD",
                inspectionId, detail);
        return toView(mapper.selectInspection(inspectionId));
    }

    @Transactional
    public InspectionView disposition(long id, DispositionRequest request) {
        AppUserDetails user = orderAccess.requireUser();
        if (!user.hasPermission("quality:disposition")) {
            throw ApiException.forbidden("QUALITY_DISPOSITION_REQUIRED",
                    "当前账号没有最终质量处置权限");
        }
        String disposition = normalizeOptional(request.disposition());
        if (disposition == null) {
            throw ApiException.badRequest("质量处置不能为空");
        }
        InspectionRow existing = mapper.lockInspection(id);
        if (existing == null) {
            throw ApiException.notFound("检验记录不存在");
        }
        orderAccess.requireAccessibleOrder(existing.orderId());
        String expected = QualityOrderAccess.trimToNull(request.expectedDisposition());
        int rows = expected == null
                ? mapper.updateDispositionIfNull(id, disposition)
                : mapper.updateDispositionIfExpected(id, disposition, expected);
        if (rows != 1) {
            throw ApiException.conflict("DISPOSITION_CHANGED",
                    "检验处置已被其他操作更新，请刷新后核对；原处置不会被静默覆盖");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", existing.orderId());
        detail.put("previousDisposition", existing.disposition());
        detail.put("disposition", disposition);
        detail.put("note", QualityOrderAccess.trimToNull(request.note()));
        auditService.record("QUALITY_DISPOSITION_RECORDED", "INSPECTION_RECORD", id, detail);
        InspectionRow updated = mapper.selectInspection(id);
        if ("REWORK".equals(disposition)) {
            // #61：REWORK 处置只生成返工建议，是否追加为生产任务由计划员确认
            reworkService.suggestFromInspection(updated, user.id());
        }
        return toView(updated);
    }

    public List<AttachmentMetadataView> attachments(long inspectionId) {
        InspectionRow inspection = mapper.selectInspection(inspectionId);
        if (inspection == null) {
            throw ApiException.notFound("检验记录不存在");
        }
        orderAccess.requireAccessibleOrder(inspection.orderId());
        return mapper.selectAttachments(inspectionId);
    }

    @Transactional
    public AttachmentMetadataView uploadAttachment(Long requestedInspectionId,
                                                   MultipartFile file,
                                                   LocalDateTime requestedRetentionUntil) {
        AppUserDetails user = orderAccess.requireUser();
        if (!user.hasPermission("quality:attachment")) {
            throw ApiException.forbidden("QUALITY_ATTACHMENT_REQUIRED", "当前账号没有质量附件上传权限");
        }
        if (requestedInspectionId == null) {
            throw ApiException.badRequest("附件必须关联检验记录");
        }
        InspectionRow inspection = mapper.lockInspection(requestedInspectionId);
        if (inspection == null) {
            throw ApiException.notFound("检验记录不存在");
        }
        orderAccess.requireAccessibleOrder(inspection.orderId());
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("请选择要上传的非空附件");
        }
        if (file.getSize() > maxAttachmentBytes) {
            throw ApiException.badRequest("附件超过大小限制：" + maxAttachmentBytes + " 字节");
        }
        String contentType = normalizeContentType(file.getContentType());
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw ApiException.badRequest("不允许的附件类型；支持 PDF、JPEG、PNG、WebP、TXT、CSV、JSON");
        }
        String originalName = safeFilename(file.getOriginalFilename());
        String lowerName = originalName.toLowerCase(Locale.ROOT);
        if (DANGEROUS_EXTENSIONS.stream().anyMatch(lowerName::endsWith)) {
            throw ApiException.badRequest("不允许上传可执行或脚本类附件");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw ApiException.badRequest("无法读取上传附件，请重新选择文件");
        }
        if (bytes.length == 0 || bytes.length > maxAttachmentBytes) {
            throw ApiException.badRequest("附件内容为空或超过大小限制");
        }
        String sha256 = sha256(bytes);
        LocalDateTime now = clock.now();
        LocalDateTime retentionUntil = retentionUntil(now, requestedRetentionUntil);
        if (retentionUntil.isBefore(inspection.retentionUntil())) {
            retentionUntil = inspection.retentionUntil();
        }

        mapper.insertAttachment(inspection.id(), originalName, contentType, bytes.length,
                sha256, bytes, retentionUntil, user.id());
        long attachmentId = mapper.lastInsertId();
        auditService.record("QUALITY_ATTACHMENT_UPLOADED", "QUALITY_ATTACHMENT",
                attachmentId, Map.of("inspectionId", inspection.id(), "orderId", inspection.orderId(),
                        "fileSize", bytes.length, "sha256", sha256));
        return mapper.selectAttachmentMetadata(attachmentId);
    }

    @Transactional
    public AttachmentContent downloadAttachment(long attachmentId) {
        AppUserDetails user = orderAccess.requireUser();
        if (!user.hasPermission("quality:attachment")) {
            throw ApiException.forbidden("QUALITY_ATTACHMENT_REQUIRED",
                    "质量证据下载需要 quality:attachment 权限；quality:view 仅可查看附件元数据");
        }
        QualityMapper.AttachmentContentRow row = mapper.selectAttachmentContent(attachmentId);
        if (row == null) {
            throw ApiException.notFound("质量附件不存在");
        }
        AttachmentMetadataView metadata = mapper.selectAttachmentMetadata(attachmentId);
        if (metadata == null || metadata.inspectionId() == null) {
            throw new IllegalStateException("Attachment metadata is incomplete");
        }
        InspectionRow inspection = mapper.selectInspection(metadata.inspectionId());
        if (inspection == null) {
            throw ApiException.notFound("附件关联的检验记录不存在");
        }
        orderAccess.requireAccessibleOrder(inspection.orderId());
        auditService.record("QUALITY_ATTACHMENT_DOWNLOADED", "QUALITY_ATTACHMENT",
                attachmentId, Map.of("inspectionId", inspection.id(), "orderId", inspection.orderId()));
        return new AttachmentContent(row.id(), row.originalName(), row.contentType(), row.content());
    }

    public AttachmentMetadataView attachmentMetadata(long attachmentId) {
        AttachmentMetadataView metadata = mapper.selectAttachmentMetadata(attachmentId);
        if (metadata == null) {
            throw ApiException.notFound("质量附件不存在");
        }
        if (metadata.inspectionId() != null) {
            InspectionRow inspection = mapper.selectInspection(metadata.inspectionId());
            if (inspection == null) {
                throw ApiException.notFound("附件关联的检验记录不存在");
            }
            orderAccess.requireAccessibleOrder(inspection.orderId());
        }
        return metadata;
    }

    private boolean canAccessLine(AppUserDetails user, String lineCode) {
        if ("ALL".equals(user.dataScope())) {
            return true;
        }
        return ("LINE".equals(user.dataScope()) || "LINE_SELF".equals(user.dataScope()))
                && user.lineCodes().contains(lineCode);
    }

    private static boolean requiresLotAndOperation(String type) {
        return TYPE_FIRST_ARTICLE.equals(type) || TYPE_SELF.equals(type)
                || TYPE_OUTSOURCING_RETURN.equals(type);
    }

    private String requireType(String rawType) {
        String type = normalizeOptional(rawType);
        if (type == null || !INSPECTION_TYPES.contains(type)) {
            throw ApiException.badRequest(
                    "检验类型必须是 IQC、FIRST_ARTICLE、SELF、FINAL 或 OUTSOURCING_RETURN");
        }
        return type;
    }

    private String requireResult(String rawResult) {
        String result = normalizeOptional(rawResult);
        if ("OK".equals(result) || "ACCEPT".equals(result)) {
            result = "PASS";
        } else if ("NG".equals(result) || "REJECT".equals(result)) {
            result = "FAIL";
        }
        if (result == null || !RESULTS.contains(result)) {
            throw ApiException.badRequest("检验结论必须是 PASS、FAIL、PENDING 或 CONDITIONAL_PASS");
        }
        return result;
    }

    private static String normalizeOptional(String value) {
        String trimmed = QualityOrderAccess.trimToNull(value);
        return trimmed == null ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private LocalDateTime retentionUntil(LocalDateTime now, LocalDateTime requested) {
        int years = settingsService.getInt("quality.retention_years", 3);
        if (years < 0 || years > 20) {
            years = 3;
        }
        LocalDateTime minimum = now.plusYears(years);
        if (requested != null && requested.isBefore(minimum)) {
            throw ApiException.badRequest("保留期限不能早于 quality.retention_years 要求的最短期限");
        }
        return requested == null ? minimum : requested;
    }

    private String normalizeMeasuredValues(JsonNode measuredValues, String drawingNo) {
        String drawing = QualityOrderAccess.trimToNull(drawingNo);
        if (measuredValues == null || measuredValues.isNull()) {
            if (drawing == null) {
                return null;
            }
            return objectMapper.createObjectNode().put("drawingNo", drawing).toString();
        }
        JsonNode root = measuredValues;
        if (root.isTextual()) {
            String text = root.asText();
            if (text.isBlank()) {
                root = objectMapper.nullNode();
            } else {
                try {
                    root = objectMapper.readTree(text);
                } catch (JsonProcessingException exception) {
                    throw ApiException.badRequest("实测值必须是合法 JSON");
                }
            }
        }
        if (root == null || root.isNull()) {
            if (drawing == null) {
                return null;
            }
            return objectMapper.createObjectNode().put("drawingNo", drawing).toString();
        }
        if (!root.isObject() && !root.isArray()) {
            throw ApiException.badRequest("实测值 JSON 顶层必须是对象或数组");
        }
        if (drawing != null) {
            ObjectNode object;
            if (root.isObject()) {
                object = (ObjectNode) root;
            } else {
                object = objectMapper.createObjectNode();
                object.set("values", root);
            }
            object.put("drawingNo", drawing);
            root = object;
        }
        String json = root.toString();
        if (json.length() > MAX_MEASURED_JSON_CHARS) {
            throw ApiException.badRequest("实测值 JSON 不能超过 " + MAX_MEASURED_JSON_CHARS + " 个字符");
        }
        return json;
    }

    private InspectionView toView(InspectionRow row) {
        JsonNode measured = null;
        if (row.measuredValuesJson() != null) {
            try {
                measured = objectMapper.readTree(row.measuredValuesJson());
            } catch (JsonProcessingException ignored) {
                // Database JSON is validated on write; metadata remains readable if legacy data differs.
            }
        }
        return new InspectionView(row.id(), row.productionNo(), row.customerOrderNo(),
                row.productName(), row.drawingNo(), row.orderId(), row.lotId(), row.lotNo(),
                row.orderOperationId(), row.seqNo(), row.operationName(), row.inspectionType(),
                row.result(), row.measuredValuesJson(), measured, row.defectReason(),
                row.disposition(), row.inspectorPersonCode(), row.inspectorName(),
                row.inspectedAt(), row.note(), row.retentionUntil(), row.createdBy(),
                row.createdByName(), row.createdAt(), row.attachmentCount());
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        return (semicolon >= 0 ? contentType.substring(0, semicolon) : contentType)
                .trim().toLowerCase(Locale.ROOT);
    }

    static String safeFilename(String originalName) {
        if (originalName == null) {
            return "quality-evidence";
        }
        String normalized = originalName.replace('\0', '_');
        int slash = Math.max(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'));
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        StringBuilder cleaned = new StringBuilder(base.length());
        for (int index = 0; index < base.length(); index++) {
            char character = base.charAt(index);
            if (Character.isISOControl(character) || character == ':' || character == '*'
                    || character == '?' || character == '"' || character == '<'
                    || character == '>' || character == '|') {
                cleaned.append('_');
            } else {
                cleaned.append(character);
            }
        }
        String result = cleaned.toString().trim();
        if (result.isEmpty() || ".".equals(result) || "..".equals(result)) {
            result = "quality-evidence";
        }
        if (result.length() > MAX_FILENAME_CHARS) {
            int dot = result.lastIndexOf('.');
            String extension = dot > 0 && result.length() - dot <= 20 ? result.substring(dot) : "";
            int end = Math.max(1, MAX_FILENAME_CHARS - extension.length());
            result = result.substring(0, end) + extension;
        }
        return result;
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
