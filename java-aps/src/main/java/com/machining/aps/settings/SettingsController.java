package com.machining.aps.settings;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {
    private final SettingsService settingsService;

    public SettingsController(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping("/public")
    @PreAuthorize("isAuthenticated()")
    public Map<String, String> publicSettings() {
        return settingsService.publicSettings();
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_settings:manage')")
    public List<SystemSettingMapper.SettingView> all() {
        return settingsService.all();
    }

    @PutMapping
    @PreAuthorize("hasAuthority('PERM_settings:manage')")
    public List<SystemSettingMapper.SettingView> update(@RequestBody Map<String, String> changes) {
        return settingsService.update(changes);
    }
}
