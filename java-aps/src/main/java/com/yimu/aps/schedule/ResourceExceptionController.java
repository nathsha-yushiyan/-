package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ResourceDtos.DowntimeRequest;
import com.yimu.aps.schedule.ResourceDtos.DowntimeView;
import com.yimu.aps.schedule.ResourceDtos.LeaveRequest;
import com.yimu.aps.schedule.ResourceDtos.LeaveView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/resources")
public class ResourceExceptionController {
    private final ResourceExceptionService service;

    public ResourceExceptionController(ResourceExceptionService service) {
        this.service = service;
    }

    @GetMapping("/downtime")
    public List<DowntimeView> downtime() {
        return service.downtime();
    }

    @PostMapping("/downtime")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DowntimeView createDowntime(@Valid @RequestBody DowntimeRequest request) {
        return service.createDowntime(request);
    }

    @PostMapping("/downtime/{id}/release")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public DowntimeView releaseDowntime(@PathVariable long id) {
        return service.releaseDowntime(id);
    }

    @GetMapping("/leave")
    public List<LeaveView> leave() {
        return service.leave();
    }

    @PostMapping("/leave")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveView createLeave(@Valid @RequestBody LeaveRequest request) {
        return service.createLeave(request);
    }

    @PostMapping("/leave/{id}/release")
    @PreAuthorize("hasAnyRole('PLANNER','ADMIN')")
    public LeaveView releaseLeave(@PathVariable long id) {
        return service.releaseLeave(id);
    }
}
