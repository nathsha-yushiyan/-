package com.machining.aps.quality;

import com.machining.aps.quality.ReworkDtos.ConfirmRequest;
import com.machining.aps.quality.ReworkDtos.CreateRequest;
import com.machining.aps.quality.ReworkDtos.ReworkView;
import com.machining.aps.quality.ReworkDtos.StatusRequest;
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
@RequestMapping("/api/rework")
public class ReworkController {
    private final ReworkService reworkService;

    public ReworkController(ReworkService reworkService) {
        this.reworkService = reworkService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_rework:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    public ReworkView create(@Valid @RequestBody CreateRequest request) {
        return reworkService.create(request);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_rework:manage')")
    public List<ReworkView> list(@RequestParam(required = false) Long orderId,
                                 @RequestParam(required = false) Long lotId,
                                 @RequestParam(required = false) String status,
                                 @RequestParam(required = false) String productionNo,
                                 @RequestParam(defaultValue = "200") int limit) {
        return reworkService.list(orderId, lotId, status, productionNo, limit);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_rework:manage')")
    public ReworkView get(@PathVariable long id) {
        return reworkService.get(id);
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('PERM_rework:manage')")
    public ReworkView updateStatus(@PathVariable long id,
                                   @Valid @RequestBody StatusRequest request) {
        return reworkService.updateStatus(id, request);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('PERM_rework:manage')")
    public ReworkView close(@PathVariable long id,
                            @RequestParam(required = false) String expectedStatus) {
        return reworkService.close(id, expectedStatus);
    }

    @GetMapping("/suggestions")
    @PreAuthorize("hasAuthority('PERM_schedule:view')")
    public List<ReworkView> suggestions(@RequestParam(defaultValue = "200") int limit) {
        return reworkService.listSuggestions(limit);
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public ReworkView confirm(@PathVariable long id,
                              @Valid @RequestBody(required = false) ConfirmRequest request) {
        return reworkService.confirm(id, request == null ? new ConfirmRequest(
                null, null, null, null, null, null, null) : request);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public ReworkView reject(@PathVariable long id,
                             @RequestParam(required = false) String expectedStatus) {
        return reworkService.reject(id, expectedStatus);
    }
}
