package com.machining.aps.maintenance;

import com.machining.aps.maintenance.MaintenanceDtos.CompleteRequest;
import com.machining.aps.maintenance.MaintenanceDtos.EquipmentOption;
import com.machining.aps.maintenance.MaintenanceDtos.MetaView;
import com.machining.aps.maintenance.MaintenanceDtos.PlanRequest;
import com.machining.aps.maintenance.MaintenanceDtos.PlanView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;

import java.util.List;

@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceController {
    private final MaintenanceService maintenanceService;

    public MaintenanceController(MaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @GetMapping("/plans")
    @PreAuthorize("hasAuthority('PERM_maintenance:view')")
    public List<PlanView> plans(
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(required = false) String equipmentCode,
            @RequestParam(required = false) String keyword) {
        return maintenanceService.plans(includeInactive, equipmentCode, keyword);
    }

    @GetMapping("/equipment")
    @PreAuthorize("hasAuthority('PERM_maintenance:view')")
    public List<EquipmentOption> equipment() {
        return maintenanceService.equipment();
    }

    @GetMapping("/meta")
    @PreAuthorize("hasAuthority('PERM_maintenance:view')")
    public MetaView meta() {
        return maintenanceService.meta();
    }

    @PostMapping("/plans")
    @PreAuthorize("hasAuthority('PERM_maintenance:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanView create(@Valid @RequestBody PlanRequest request) {
        return maintenanceService.create(request);
    }

    @PutMapping("/plans/{id}")
    @PreAuthorize("hasAuthority('PERM_maintenance:edit')")
    public PlanView update(@PathVariable long id,
                           @Valid @RequestBody PlanRequest request) {
        return maintenanceService.update(id, request);
    }

    @PostMapping("/plans/{id}/deactivate")
    @PreAuthorize("hasAuthority('PERM_maintenance:edit')")
    public PlanView deactivate(@PathVariable long id) {
        return maintenanceService.setActive(id, false);
    }

    @PostMapping("/plans/{id}/activate")
    @PreAuthorize("hasAuthority('PERM_maintenance:edit')")
    public PlanView activate(@PathVariable long id) {
        return maintenanceService.setActive(id, true);
    }

    @PostMapping("/plans/{id}/complete")
    @PreAuthorize("hasAuthority('PERM_maintenance:edit')")
    public PlanView complete(@PathVariable long id,
                             @RequestBody(required = false) CompleteRequest request) {
        return maintenanceService.complete(id, request);
    }
}
