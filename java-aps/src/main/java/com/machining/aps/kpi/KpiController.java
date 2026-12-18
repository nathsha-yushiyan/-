package com.machining.aps.kpi;

import com.machining.aps.kpi.KpiDtos.DetailResponse;
import com.machining.aps.kpi.KpiDtos.FilterOptions;
import com.machining.aps.kpi.KpiDtos.SummaryResponse;
import com.machining.aps.kpi.KpiDtos.TrendResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/kpi")
public class KpiController {
    private final KpiService service;

    public KpiController(KpiService service) {
        this.service = service;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('PERM_kpi:view')")
    public SummaryResponse summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String lineCode,
            @RequestParam(required = false) String customer,
            @RequestParam(required = false) String groupCode) {
        return service.summary(service.createFilter(from, to, lineCode, customer, groupCode));
    }

    @GetMapping("/trend")
    @PreAuthorize("hasAuthority('PERM_kpi:view')")
    public TrendResponse trend(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String lineCode,
            @RequestParam(required = false) String customer,
            @RequestParam(required = false) String groupCode,
            @RequestParam(defaultValue = "delivery") String metric,
            @RequestParam(defaultValue = "day") String granularity) {
        return service.trend(service.createFilter(from, to, lineCode, customer, groupCode),
                metric, granularity);
    }

    @GetMapping("/details")
    @PreAuthorize("hasAuthority('PERM_kpi:view')")
    public DetailResponse details(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String lineCode,
            @RequestParam(required = false) String customer,
            @RequestParam(required = false) String groupCode,
            @RequestParam String type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size) {
        return service.details(service.createFilter(from, to, lineCode, customer, groupCode),
                type, page, size);
    }

    @GetMapping("/filters")
    @PreAuthorize("hasAuthority('PERM_kpi:view')")
    public FilterOptions filters(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String lineCode,
            @RequestParam(required = false) String customer,
            @RequestParam(required = false) String groupCode) {
        return service.options(service.createFilter(from, to, lineCode, customer, groupCode));
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('PERM_kpi:export')")
    public void export(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String lineCode,
            @RequestParam(required = false) String customer,
            @RequestParam(required = false) String groupCode,
            @RequestParam String type,
            HttpServletResponse response) throws java.io.IOException {
        KpiDetailType detailType = KpiDetailType.parse(type);
        KpiFilter filter = service.createFilter(from, to, lineCode, customer, groupCode);
        service.assertExportAllowed(filter, detailType);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + service.exportFileName(detailType, to) + "\"");
        response.setHeader("Cache-Control", "no-store");
        OutputStreamWriter writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8);
        service.exportCsv(filter, detailType, writer);
    }
}
