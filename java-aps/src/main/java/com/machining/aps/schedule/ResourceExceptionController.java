package com.machining.aps.schedule;

import com.machining.aps.schedule.ResourceDtos.DowntimeRequest;
import com.machining.aps.schedule.ResourceDtos.DowntimeView;
import com.machining.aps.schedule.ResourceDtos.LeaveRequest;
import com.machining.aps.schedule.ResourceDtos.LeaveView;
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
@PreAuthorize("hasAuthority('PERM_exception:view')")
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
    @PreAuthorize("hasAuthority('PERM_exception:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public DowntimeView createDowntime(@Valid @RequestBody DowntimeRequest request) {
        return service.createDowntime(request);
    }

    @PostMapping("/downtime/{id}/release")
    @PreAuthorize("hasAuthority('PERM_exception:edit')")
    public DowntimeView releaseDowntime(@PathVariable long id) {
        return service.releaseDowntime(id);
    }

    @GetMapping("/leave")
    public List<LeaveView> leave() {
        return service.leave();
    }

    @PostMapping("/leave")
    @PreAuthorize("hasAuthority('PERM_exception:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveView createLeave(@Valid @RequestBody LeaveRequest request) {
        return service.createLeave(request);
    }

    @PostMapping("/leave/{id}/release")
    @PreAuthorize("hasAuthority('PERM_exception:edit')")
    public LeaveView releaseLeave(@PathVariable long id) {
        return service.releaseLeave(id);
    }
}
