package com.machining.aps.auth;

import com.machining.aps.auth.UserAdminService.AuthorizationOptions;
import com.machining.aps.auth.UserAdminService.CreatePositionRequest;
import com.machining.aps.auth.UserAdminService.PositionDetail;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/rbac")
@PreAuthorize("hasAuthority('PERM_user:manage')")
public class RbacAdminController {
    private final UserAdminService userAdminService;
    private final AccountTemplateService accountTemplateService;

    public RbacAdminController(UserAdminService userAdminService,
                               AccountTemplateService accountTemplateService) {
        this.userAdminService = userAdminService;
        this.accountTemplateService = accountTemplateService;
    }

    @GetMapping("/permissions")
    public List<RbacMapper.PermissionDefinitionView> permissions() {
        return userAdminService.permissionDefinitions();
    }

    @GetMapping("/options")
    public AuthorizationOptions options() {
        return userAdminService.authorizationOptions();
    }

    @GetMapping("/positions")
    public List<PositionDetail> positions() {
        return userAdminService.positions();
    }

    @GetMapping("/account-templates")
    public List<AccountTemplateService.TemplateView> accountTemplates() {
        return accountTemplateService.templates();
    }

    @PostMapping("/positions")
    public PositionDetail createPosition(@Valid @RequestBody CreatePositionRequest request) {
        return userAdminService.createPosition(request);
    }

    @PutMapping("/positions/{code}/permissions")
    public PositionDetail updatePosition(@PathVariable String code,
                                         @Valid @RequestBody PositionPermissionsRequest request) {
        return userAdminService.updatePositionPermissions(code, request.permissions());
    }

    public record PositionPermissionsRequest(List<String> permissions) {
    }
}
