package com.machining.aps.report;

import com.machining.aps.report.ReportDtos.EquipmentOption;
import com.machining.aps.report.ReportDtos.LotOption;
import com.machining.aps.report.ReportDtos.OperationView;
import com.machining.aps.report.ReportDtos.ReportView;
import com.machining.aps.report.ReportDtos.SubmitRequest;
import com.machining.aps.report.ReportDtos.SubmitResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/reports")
@PreAuthorize("hasAuthority('PERM_report:view')")
public class ReportController {
    private final ReportSubmissionService submissionService;
    private final ReportService reportService;

    public ReportController(ReportSubmissionService submissionService, ReportService reportService) {
        this.submissionService = submissionService;
        this.reportService = reportService;
    }

    @GetMapping("/operations")
    public List<OperationView> operations(
            @RequestParam(required = false) Long orderId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean includeCompleted,
            @RequestParam(defaultValue = "200") int limit
    ) {
        return reportService.operations(orderId, keyword, includeCompleted, limit);
    }

    @GetMapping("/operations/{operationId}/lots")
    public List<LotOption> lots(@PathVariable long operationId) {
        return reportService.lots(operationId);
    }

    @GetMapping("/equipment")
    public List<EquipmentOption> equipment(
            @RequestParam long operationId,
            @RequestParam(required = false) String personCode
    ) {
        return reportService.equipment(operationId, personCode);
    }

    @GetMapping
    public List<ReportView> reports(
            @RequestParam(required = false) Long orderId,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return reportService.reports(orderId, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_report:create')")
    @ResponseStatus(HttpStatus.CREATED)
    public SubmitResult submit(@Valid @RequestBody SubmitRequest request) {
        return submissionService.submit(request);
    }
}
