package com.yimu.aps.report;

import com.yimu.aps.report.ReportDtos.OperationView;
import com.yimu.aps.report.ReportDtos.ReportView;
import com.yimu.aps.report.ReportDtos.SubmitRequest;
import com.yimu.aps.report.ReportDtos.SubmitResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/reports")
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

    @GetMapping
    public List<ReportView> reports(
            @RequestParam(required = false) Long orderId,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return reportService.reports(orderId, limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubmitResult submit(@Valid @RequestBody SubmitRequest request) {
        return submissionService.submit(request);
    }
}
