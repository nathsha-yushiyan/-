package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ScheduleDtos.DetailView;
import com.yimu.aps.schedule.ScheduleDtos.PreviewRequest;
import com.yimu.aps.schedule.ScheduleDtos.PublishRequest;
import com.yimu.aps.schedule.ScheduleDtos.RunView;
import com.yimu.aps.schedule.ScheduleModels.Comparison;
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
@RequestMapping("/api/schedule")
public class ScheduleController {
    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DetailView preview(@Valid @RequestBody(required = false) PreviewRequest request) {
        return scheduleService.preview(request == null ? new PreviewRequest(null, null, null) : request);
    }

    @GetMapping("/runs")
    public List<RunView> runs() {
        return scheduleService.runs();
    }

    @GetMapping("/runs/latest")
    public DetailView latest() {
        return scheduleService.latest();
    }

    @GetMapping("/runs/{id}")
    public DetailView run(@PathVariable long id) {
        return scheduleService.run(id);
    }

    @GetMapping("/current")
    public DetailView current() {
        return scheduleService.currentPublished();
    }

    @GetMapping("/compare")
    public Comparison compare(@RequestParam long baseRunId, @RequestParam long currentRunId) {
        return scheduleService.compare(baseRunId, currentRunId);
    }

    @PostMapping("/runs/{id}/publish")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public DetailView publish(
            @PathVariable long id,
            @RequestBody(required = false) PublishRequest request
    ) {
        boolean acknowledgeUnassigned = request != null
                && Boolean.TRUE.equals(request.acknowledgeUnassigned());
        return scheduleService.publish(id, acknowledgeUnassigned);
    }

    @PostMapping("/runs/{id}/baseline")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public DetailView baseline(@PathVariable long id) {
        return scheduleService.setBaseline(id);
    }
}
