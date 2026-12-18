package com.machining.aps.workflow;

import com.machining.aps.workflow.PlanWorkflowDtos.DecisionRequest;
import com.machining.aps.workflow.PlanWorkflowDtos.PlanFlowView;
import com.machining.aps.workflow.PlanWorkflowDtos.SignRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/workflow/plans")
public class PlanWorkflowController {
    private final PlanWorkflowService workflowService;

    public PlanWorkflowController(PlanWorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_plan:submit', 'PERM_plan:approve', "
            + "'PERM_plan:sign', 'PERM_schedule:publish')")
    public List<PlanFlowView> flows() {
        return workflowService.flows();
    }

    @GetMapping("/runs/{runId}")
    @PreAuthorize("hasAnyAuthority('PERM_plan:submit', 'PERM_plan:approve', "
            + "'PERM_plan:sign', 'PERM_schedule:publish')")
    public PlanFlowView flow(@PathVariable long runId) {
        return workflowService.flow(runId);
    }

    @PostMapping("/runs/{runId}/submit")
    @PreAuthorize("hasAuthority('PERM_plan:submit')")
    public PlanFlowView submit(@PathVariable long runId,
                               @Valid @RequestBody(required = false) DecisionRequest request) {
        return workflowService.submit(runId, comment(request));
    }

    @PostMapping("/runs/{runId}/approve")
    @PreAuthorize("hasAnyAuthority('PERM_plan:approve', 'PERM_schedule:publish')")
    public PlanFlowView approve(@PathVariable long runId,
                                @Valid @RequestBody(required = false) DecisionRequest request) {
        return workflowService.approve(runId, comment(request));
    }

    @PostMapping("/runs/{runId}/reject")
    @PreAuthorize("hasAnyAuthority('PERM_plan:approve', 'PERM_schedule:publish')")
    public PlanFlowView reject(@PathVariable long runId,
                               @Valid @RequestBody(required = false) DecisionRequest request) {
        return workflowService.reject(runId, comment(request));
    }

    @PostMapping("/runs/{runId}/sign")
    @PreAuthorize("hasAnyAuthority('PERM_plan:sign', 'PERM_schedule:publish')")
    public PlanFlowView sign(@PathVariable long runId,
                             @Valid @RequestBody(required = false) SignRequest request) {
        SignRequest body = request == null ? new SignRequest(null, null) : request;
        return workflowService.sign(runId, body.lineCode(), body.comment());
    }

    private static String comment(DecisionRequest request) {
        return request == null ? null : request.comment();
    }
}
