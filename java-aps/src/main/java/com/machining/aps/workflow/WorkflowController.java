package com.machining.aps.workflow;

import com.machining.aps.workflow.WorkflowDtos.CreateRequest;
import com.machining.aps.workflow.WorkflowDtos.DecisionRequest;
import com.machining.aps.workflow.WorkflowDtos.OptionsView;
import com.machining.aps.workflow.WorkflowDtos.RequestView;
import com.machining.aps.workflow.WorkflowDtos.UrgentImpactRequest;
import com.machining.aps.schedule.ScheduleDtos.UrgentImpactView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/workflow/requests")
@PreAuthorize("isAuthenticated()")
public class WorkflowController {
    private final WorkflowService service;

    public WorkflowController(WorkflowService service) {
        this.service = service;
    }

    @GetMapping
    public List<RequestView> requests(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String requestType,
            @RequestParam(defaultValue = "100") int limit) {
        return service.requests(status, requestType, limit);
    }

    @GetMapping("/options")
    public OptionsView options(@RequestParam String requestType,
                               @RequestParam(required = false) String keyword,
                               @RequestParam(defaultValue = "50") int limit) {
        return service.options(requestType, keyword, limit);
    }

    @GetMapping("/{id}")
    public RequestView get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/urgent-impact")
    public UrgentImpactView urgentImpact(@RequestBody UrgentImpactRequest request) {
        return service.urgentImpact(request);
    }

    @PostMapping
    public RequestView create(@Valid @RequestBody CreateRequest request) {
        return service.create(request);
    }

    @PostMapping("/{id}/approve")
    public RequestView approve(@PathVariable long id,
                               @Valid @RequestBody(required = false) DecisionRequest request) {
        return service.approve(id, comment(request));
    }

    @PostMapping("/{id}/reject")
    public RequestView reject(@PathVariable long id,
                              @Valid @RequestBody(required = false) DecisionRequest request) {
        return service.reject(id, comment(request));
    }

    @PostMapping("/{id}/cancel")
    public RequestView cancel(@PathVariable long id,
                              @Valid @RequestBody(required = false) DecisionRequest request) {
        return service.cancel(id, comment(request));
    }

    private static String comment(DecisionRequest request) {
        return request == null ? null : request.comment();
    }
}
