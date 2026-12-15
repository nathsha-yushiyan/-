package com.yimu.aps.report;

import com.yimu.aps.report.WorkReportDtos.OperationList;
import com.yimu.aps.report.WorkReportDtos.RecentList;
import com.yimu.aps.report.WorkReportDtos.ReportRequest;
import com.yimu.aps.report.WorkReportDtos.ReportResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
public class WorkReportController {
    private final WorkReportService reportService;

    public WorkReportController(WorkReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/operations")
    public OperationList operations() {
        return new OperationList(reportService.operations());
    }

    @GetMapping("/recent")
    public RecentList recent() {
        return new RecentList(reportService.recent());
    }

    @PostMapping
    public ReportResult submit(@RequestBody ReportRequest request) {
        return reportService.submit(request);
    }
}
