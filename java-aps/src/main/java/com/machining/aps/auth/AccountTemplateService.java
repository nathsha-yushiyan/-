package com.machining.aps.auth;

import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import com.machining.aps.auth.UserAdminService.CreateUserRequest;
import com.machining.aps.auth.UserAdminService.OverrideRequest;
import com.machining.aps.auth.UserAdminService.UserView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 账号模板 = 基础角色（ADMIN/PLANNER/OPERATOR）+ 岗位权限包 + 默认数据范围 + 个人覆盖，
 * 让特性化岗位账号以“继承基础角色再收窄”的方式批量创建。
 * 模板只提供可配置起点，不构成企业已发布授权；建号后仍可逐账号调整。
 */
@Service
@Transactional(readOnly = true)
public class AccountTemplateService {
    private final AccountTemplateMapper templateMapper;
    private final UserAdminService userAdminService;
    private final AuditService auditService;

    public AccountTemplateService(AccountTemplateMapper templateMapper,
                                  UserAdminService userAdminService,
                                  AuditService auditService) {
        this.templateMapper = templateMapper;
        this.userAdminService = userAdminService;
        this.auditService = auditService;
    }

    public List<TemplateView> templates() {
        return templateMapper.findActive().stream()
                .map(row -> new TemplateView(row.code(), row.name(), row.description(),
                        row.baseRole(), row.dataScope(), row.builtIn(),
                        templateMapper.findPositions(row.code()),
                        templateMapper.findOverrides(row.code()).stream()
                                .map(item -> new OverrideView(item.permission(), item.effect()))
                                .toList()))
                .toList();
    }

    @Transactional
    public UserView createFromTemplate(CreateFromTemplateRequest request) {
        AccountTemplateMapper.TemplateRow template = templateMapper.findByCode(
                request.templateCode().trim());
        if (template == null || !template.active()) {
            throw ApiException.notFound("账号模板不存在或已停用");
        }
        List<String> positions = templateMapper.findPositions(template.code());
        List<OverrideRequest> overrides = templateMapper.findOverrides(template.code()).stream()
                .map(row -> new OverrideRequest(row.permission(), row.effect()))
                .toList();
        List<String> lineScopes = request.lineScopes() == null ? List.of() : request.lineScopes();
        CreateUserRequest create = new CreateUserRequest(
                request.username().trim(),
                request.displayName().trim(),
                template.baseRole(),
                request.personCode() == null || request.personCode().isBlank()
                        ? null : request.personCode().trim(),
                request.password(),
                positions,
                template.dataScope(),
                lineScopes,
                overrides);
        UserView created = userAdminService.create(create);
        auditService.record("USER_CREATED_FROM_TEMPLATE", "ACCOUNT_TEMPLATE", created.id(),
                java.util.Map.of("username", created.username(), "templateCode", template.code()));
        return created;
    }

    public record TemplateView(String code, String name, String description, String baseRole,
                               String dataScope, boolean builtIn, List<String> positionCodes,
                               List<OverrideView> overrides) {
    }

    public record OverrideView(String permission, String effect) {
    }

    public record CreateFromTemplateRequest(
            @NotBlank @Size(max = 64) String templateCode,
            @NotBlank
            @Pattern(regexp = "[A-Za-z0-9_.-]{3,64}",
                    message = "用户名需为 3—64 位字母、数字、点、下划线或短横线")
            String username,
            @NotBlank @Size(max = 64) String displayName,
            @NotBlank @Size(min = 8, max = 72) String password,
            @Size(max = 32) String personCode,
            List<String> lineScopes) {
    }
}
