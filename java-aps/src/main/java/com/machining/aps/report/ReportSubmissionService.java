package com.machining.aps.report;

import com.machining.aps.report.ReportDtos.SubmitRequest;
import com.machining.aps.report.ReportDtos.SubmitResult;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class ReportSubmissionService {
    private final ReportService reportService;

    public ReportSubmissionService(ReportService reportService) {
        this.reportService = reportService;
    }

    public SubmitResult submit(SubmitRequest request) {
        try {
            return reportService.submit(request);
        } catch (DuplicateKeyException exception) {
            // A concurrent request with the same idempotency key can win the unique-key insert.
            // Its transaction has committed by the time MySQL returns 1062, so read it in a new tx.
            return reportService.findDuplicate(request);
        }
    }
}
