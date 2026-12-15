package com.yimu.aps.master;

import com.yimu.aps.master.MasterViews.ResourceDirectory;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/master")
public class MasterController {
    private final MasterService masterService;

    public MasterController(MasterService masterService) {
        this.masterService = masterService;
    }

    @GetMapping("/lines")
    public List<LineTemplate> lines() {
        return masterService.lines();
    }

    @GetMapping("/routes")
    public List<RouteTemplate> routes(@RequestParam(required = false) String lineCode) {
        return masterService.routes(lineCode);
    }

    @GetMapping("/order-form")
    public OrderForm orderForm(@RequestParam(required = false) String lineCode) {
        return new OrderForm(masterService.lines(), masterService.routes(lineCode));
    }

    @GetMapping("/resources")
    public ResourceDirectory resources() {
        return masterService.resources();
    }

    @PutMapping("/routes/{code}/hours")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public RouteTemplate updateRouteHours(
            @PathVariable String code,
            @Valid @RequestBody RouteHoursRequest request
    ) {
        return masterService.updateRouteHours(code, request);
    }

    public record OrderForm(List<LineTemplate> lines, List<RouteTemplate> routes) {
    }
}
