package com.machining.aps.quality;

import com.machining.aps.quality.ReworkDtos.ReworkView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only quality view; all /api/rework mutations require rework:manage. */
@RestController
@RequestMapping("/api/quality/rework")
public class QualityReworkController {
    private final ReworkService reworkService;

    public QualityReworkController(ReworkService reworkService) {
        this.reworkService = reworkService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public List<ReworkView> list(@RequestParam(required = false) Long orderId,
                                 @RequestParam(required = false) Long lotId,
                                 @RequestParam(required = false) String status,
                                 @RequestParam(required = false) String productionNo,
                                 @RequestParam(defaultValue = "200") int limit) {
        return reworkService.list(orderId, lotId, status, productionNo, limit);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_quality:view')")
    public ReworkView get(@PathVariable long id) {
        return reworkService.get(id);
    }
}
