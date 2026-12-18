package com.machining.aps.quality;

import com.machining.aps.quality.TraceDtos.TraceView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/trace")
public class TraceController {
    private final TraceService traceService;

    public TraceController(TraceService traceService) {
        this.traceService = traceService;
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize("hasAuthority('PERM_trace:view')")
    public TraceView order(@PathVariable long orderId) {
        return traceService.byOrderId(orderId);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_trace:view')")
    public TraceView byProductionNo(@RequestParam(required = false) String productionNo) {
        return traceService.byProductionNo(productionNo);
    }
}
