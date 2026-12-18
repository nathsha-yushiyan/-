package com.machining.aps.master;

import com.machining.aps.master.CalendarRequests.ExceptionRequest;
import com.machining.aps.master.CalendarRequests.ShiftRequest;
import com.machining.aps.master.CalendarViews.CalendarDirectory;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master/calendar")
public class CalendarController {
    private final CalendarService calendarService;

    public CalendarController(CalendarService calendarService) {
        this.calendarService = calendarService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_master:view')")
    public CalendarDirectory directory() {
        return calendarService.directory();
    }

    @PostMapping("/shifts")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public CalendarDirectory createShift(@Valid @RequestBody ShiftRequest request) {
        return calendarService.createShift(request);
    }

    @PutMapping("/shifts/{id}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public CalendarDirectory updateShift(@PathVariable long id,
                                         @Valid @RequestBody ShiftRequest request) {
        return calendarService.updateShift(id, request);
    }

    @PostMapping("/exceptions")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public CalendarDirectory createException(@Valid @RequestBody ExceptionRequest request) {
        return calendarService.createException(request);
    }

    @PutMapping("/exceptions/{id}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public CalendarDirectory updateException(@PathVariable long id,
                                             @Valid @RequestBody ExceptionRequest request) {
        return calendarService.updateException(id, request);
    }

    @DeleteMapping("/exceptions/{id}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public CalendarDirectory deleteException(@PathVariable long id) {
        return calendarService.deleteException(id);
    }
}
