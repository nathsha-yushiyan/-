package com.machining.aps.quality;

import com.machining.aps.quality.QualityDtos.AttachmentContent;
import com.machining.aps.quality.QualityDtos.AttachmentMetadataView;
import com.machining.aps.quality.QualityDtos.CreateInspectionRequest;
import com.machining.aps.quality.QualityDtos.DispositionRequest;
import com.machining.aps.quality.QualityDtos.InspectionView;
import com.machining.aps.quality.QualityDtos.OrderContext;
import com.machining.aps.quality.QualityDtos.OrderOption;
import com.machining.aps.quality.QualityDtos.PersonOption;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/quality")
public class QualityController {
    private final QualityService qualityService;

    public QualityController(QualityService qualityService) {
        this.qualityService = qualityService;
    }

    @GetMapping("/orders")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public List<OrderOption> orders(@RequestParam(required = false) String keyword,
                                   @RequestParam(defaultValue = "100") int limit) {
        return qualityService.orders(keyword, limit);
    }

    @GetMapping("/orders/{orderId}/context")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public OrderContext context(@PathVariable long orderId) {
        return qualityService.context(orderId);
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public OrderContext contextAlias(@PathVariable long orderId) {
        return qualityService.context(orderId);
    }

    @GetMapping("/people")
    @PreAuthorize("hasAnyAuthority('PERM_quality:view', 'PERM_quality:inspect')")
    public List<PersonOption> people(@RequestParam(defaultValue = "200") int limit) {
        return qualityService.people(limit);
    }

    @GetMapping("/inspections")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public com.machining.aps.common.PageResponse<InspectionView> inspections(
            @RequestParam(required = false) Long orderId,
            @RequestParam(required = false) Long lotId,
            @RequestParam(required = false) Long orderOperationId,
            @RequestParam(required = false) Long operationId,
            @RequestParam(required = false) String inspectionType,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String productionNo,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        Long operation = orderOperationId != null ? orderOperationId : operationId;
        String effectiveType = inspectionType != null ? inspectionType : type;
        return qualityService.pageInspections(orderId, lotId, operation, effectiveType,
                result, productionNo,
                com.machining.aps.common.PageRequests.normalizePage(page),
                com.machining.aps.common.PageRequests.normalizeSize(size));
    }

    @GetMapping("/inspections/{id}")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public InspectionView inspection(@PathVariable long id) {
        return qualityService.inspection(id);
    }

    @PostMapping("/inspections")
    @PreAuthorize("hasAuthority('PERM_quality:inspect')")
    @ResponseStatus(HttpStatus.CREATED)
    public InspectionView createInspection(@Valid @RequestBody CreateInspectionRequest request) {
        return qualityService.createInspection(request);
    }

    @PostMapping("/inspections/{id}/disposition")
    @PreAuthorize("hasAuthority('PERM_quality:disposition')")
    public InspectionView disposition(@PathVariable long id,
                                      @Valid @RequestBody DispositionRequest request) {
        return qualityService.disposition(id, request);
    }

    @GetMapping("/inspections/{inspectionId}/attachments")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public List<AttachmentMetadataView> attachments(@PathVariable long inspectionId) {
        return qualityService.attachments(inspectionId);
    }

    @PostMapping("/inspections/{inspectionId}/attachments")
    @PreAuthorize("hasAuthority('PERM_quality:attachment')")
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentMetadataView uploadToInspection(
            @PathVariable long inspectionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime retentionUntil) {
        return qualityService.uploadAttachment(inspectionId, file, retentionUntil);
    }

    @PostMapping("/attachments")
    @PreAuthorize("hasAuthority('PERM_quality:attachment')")
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentMetadataView upload(
            @RequestParam(required = false) Long inspectionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime retentionUntil) {
        return qualityService.uploadAttachment(inspectionId, file, retentionUntil);
    }

    @GetMapping("/attachments/{id}")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public AttachmentMetadataView attachment(@PathVariable long id) {
        return qualityService.attachmentMetadata(id);
    }

    @GetMapping({"/attachments/{id}/download", "/attachments/{id}/content"})
    @PreAuthorize("hasAuthority('PERM_quality:attachment')")
    public ResponseEntity<byte[]> download(@PathVariable long id) {
        AttachmentContent attachment = qualityService.downloadAttachment(id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(attachment.originalName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(attachment.contentType()))
                .contentLength(attachment.content().length)
                .body(attachment.content());
    }
}
