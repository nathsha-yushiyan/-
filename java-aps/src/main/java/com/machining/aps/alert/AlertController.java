package com.machining.aps.alert;

import com.machining.aps.alert.AlertDtos.AcknowledgeRequest;
import com.machining.aps.alert.AlertDtos.AcknowledgeResult;
import com.machining.aps.alert.AlertDtos.AlertView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/alerts")
@PreAuthorize("hasAuthority('PERM_alert:view')")
public class AlertController {

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    public AlertView view(@RequestParam(required = false) String lineCode,
                          @RequestParam(required = false) String category,
                          @RequestParam(required = false) String source,
                          @RequestParam(required = false) String severity,
                          @RequestParam(required = false) String status,
                          @RequestParam(required = false) String keyword,
                          @RequestParam(required = false) Integer limit) {
        return alertService.view(lineCode, category, source, severity, status, keyword, limit);
    }

    @PostMapping("/acknowledge")
    public AcknowledgeResult acknowledge(@Valid @RequestBody AcknowledgeRequest request) {
        return alertService.acknowledge(request);
    }

    @PostMapping("/unacknowledge")
    public AcknowledgeResult unacknowledge(@Valid @RequestBody AcknowledgeRequest request) {
        return alertService.unacknowledge(request);
    }
}
