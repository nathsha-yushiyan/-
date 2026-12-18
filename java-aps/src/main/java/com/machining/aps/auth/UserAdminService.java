package com.machining.aps.auth;

import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class UserAdminService {
    private static final Set<String> ROLES = Set.of("ADMIN", "PLANNER", "OPERATOR");

    private static final Set<String> DATA_SCOPES = Set.of("ALL", "LINE", "SELF", "LINE_SELF");

    private final AppUserMapper userMapper;
    private final RbacService rbacService;
    private final RbacMapper rbacMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserAdminService(AppUserMapper userMapper, RbacService rbacService,
                            RbacMapper rbacMapper, PasswordEncoder passwordEncoder,
                            AuditService auditService) {
        this.userMapper = userMapper;
        this.rbacService = rbacService;
        this.rbacMapper = rbacMapper;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    public List<UserView> users() {
        return userMapper.findAll().stream().map(this::toView).toList();
    }

    @Transactional
    public UserView create(CreateUserRequest request) {
        String username = request.username().trim();
        String role = validateRole(request.role());
        String personCode = validatePerson(request.personCode(), role, request.positionCodes());
        if (userMapper.countByUsername(username) > 0) {
            throw ApiException.conflict("USERNAME_EXISTS", "用户名已存在");
        }
        userMapper.insert(username, passwordEncoder.encode(request.password()),
                request.displayName().trim(), role, personCode);
        AppUser created = userMapper.findByUsername(username);
        String dataScope = validateDataScope(request.dataScope(), role, request.positionCodes());
        userMapper.updateDataScope(created.id(), dataScope);
        replaceAuthorization(created.id(), request.positionCodes(), request.lineScopes(),
                request.overrides());
        auditService.record("USER_CREATED", "USER", created.id(),
                Map.of("username", username, "role", role, "dataScope", dataScope));
        return toView(requireUser(created.id()));
    }

    @Transactional
    public UserView update(long id, UpdateUserRequest request) {
        AppUser existing = requireUser(id);
        String role = validateRole(request.role());
        List<String> effectivePositions = request.positionCodes() != null
                ? request.positionCodes()
                : rbacService.load(existing).positions();
        String personCode = validatePerson(request.personCode(), role, effectivePositions);
        Long currentId = CurrentUser.details().map(AppUserDetails::id).orElse(null);
        if (Long.valueOf(id).equals(currentId)
                && (!request.active() || !"ADMIN".equals(role))) {
            throw ApiException.conflict("SELF_LOCKOUT",
                    "不能停用当前登录账号，也不能移除自己的管理员角色");
        }
        if (existing.active() && "ADMIN".equals(existing.role())
                && (!request.active() || !"ADMIN".equals(role))
                && userMapper.countActiveAdmins() <= 1) {
            throw ApiException.conflict("LAST_ADMIN",
                    "系统必须至少保留一个启用的 ADMIN 账号");
        }
        int changed = userMapper.updateProfile(id, request.displayName().trim(),
                role, personCode, request.active());
        if (changed != 1) {
            throw new IllegalStateException("User profile update did not affect exactly one row");
        }
        String requestedScope = request.dataScope();
        if (requestedScope == null && !role.equals(existing.role())) {
            requestedScope = "OPERATOR".equals(role) ? "SELF" : "ALL";
        }
        if (requestedScope != null) {
            userMapper.updateDataScope(id,
                    validateDataScope(requestedScope, role, effectivePositions));
        }
        replaceAuthorization(id, request.positionCodes(), request.lineScopes(), request.overrides());
        ensureActiveAdminManager();
        if (Long.valueOf(id).equals(currentId) && request.overrides() != null
                && request.overrides().stream().anyMatch(o -> "user:manage".equals(o.permission())
                && "DENY".equals(o.effect()))) {
            throw ApiException.conflict("SELF_LOCKOUT", "不能拒绝自己的账号权限管理项");
        }
        auditService.record("USER_UPDATED", "USER", id,
                Map.of("username", existing.username(), "role", role, "active", request.active()));
        return toView(requireUser(id));
    }

    @Transactional
    public Map<String, Boolean> resetPassword(long id, ResetPasswordRequest request) {
        AppUser existing = requireUser(id);
        userMapper.updatePassword(id, passwordEncoder.encode(request.newPassword()));
        auditService.record("USER_PASSWORD_RESET", "USER", id,
                Map.of("username", existing.username()));
        return Map.of("changed", true);
    }

    private UserView toView(AppUser user) {
        RbacService.PermissionState state = rbacService.load(user);
        List<OverrideView> overrides = rbacMapper.findOverrides(user.id()).stream()
                .map(row -> new OverrideView(row.code(), row.effect())).toList();
        return new UserView(user.id(), user.username(), user.displayName(), user.role(),
                user.personCode(), user.active(), user.createdAt(), state.dataScope(),
                state.positions(), state.lineCodes(), state.permissions(), overrides);
    }

    private void ensureActiveAdminManager() {
        boolean hasManager = userMapper.findAll().stream()
                .filter(user -> user.active() && "ADMIN".equals(user.role()))
                .anyMatch(user -> rbacService.load(user).permissions().contains("user:manage"));
        if (!hasManager) {
            throw ApiException.conflict("LAST_ADMIN",
                    "系统必须至少保留一个拥有账号权限管理项的启用 ADMIN");
        }
    }

    private String validateDataScope(String requested, String role, List<String> positionCodes) {
        String scope = requested == null || requested.isBlank()
                ? ("OPERATOR".equals(role) ? "SELF" : "ALL") : requested.trim().toUpperCase();
        if (!DATA_SCOPES.contains(scope)) {
            throw ApiException.badRequest("数据范围必须是 ALL、LINE、SELF 或 LINE_SELF");
        }
        // 兼任职能岗位包（检验、库房、经营层等）的操作员账号可经授权使用全厂范围；
        // 纯基础操作员仍只限 SELF/LINE_SELF，避免本人报工身份看到全厂数据。
        boolean hasFunctionalPosition = positionCodes != null && !positionCodes.isEmpty();
        if ("OPERATOR".equals(role) && "ALL".equals(scope) && !hasFunctionalPosition) {
            throw ApiException.badRequest(
                    "基础操作员不能使用全厂数据范围；如需全厂范围，请先兼任职能岗位包，或使用 SELF / LINE_SELF");
        }
        return scope;
    }

    private void replaceAuthorization(long userId, List<String> positionCodes,
                                       List<String> lineCodes, List<OverrideRequest> overrides) {
        if (positionCodes != null) {
            Set<String> unique = Set.copyOf(positionCodes);
            unique.forEach(rbacService::validatePosition);
            rbacMapper.deleteUserPositions(userId);
            unique.forEach(code -> rbacMapper.insertUserPosition(userId, code));
        }
        if (lineCodes != null) {
            Set<String> unique = Set.copyOf(lineCodes);
            unique.forEach(rbacService::validateLine);
            rbacMapper.deleteUserLines(userId);
            unique.forEach(code -> rbacMapper.insertUserLine(userId, code));
        }
        if (overrides != null) {
            Set<String> seen = new java.util.HashSet<>();
            rbacMapper.deleteUserOverrides(userId);
            for (OverrideRequest override : overrides) {
                if (override == null || override.permission() == null
                        || !seen.add(override.permission())) {
                    throw ApiException.badRequest("权限覆盖项不能为空或重复");
                }
                rbacService.validatePermission(override.permission());
                String effect = override.effect() == null ? "" : override.effect().toUpperCase();
                if (!Set.of("ALLOW", "DENY").contains(effect)) {
                    throw ApiException.badRequest("权限覆盖效果只能是 ALLOW 或 DENY");
                }
                rbacMapper.insertUserOverride(userId, override.permission(), effect);
            }
        }
    }

    public List<RbacMapper.PermissionDefinitionView> permissionDefinitions() {
        return rbacMapper.findAllPermissions();
    }

    public AuthorizationOptions authorizationOptions() {
        return new AuthorizationOptions(rbacMapper.findLineOptions(), rbacMapper.findPersonOptions());
    }

    public List<PositionDetail> positions() {
        return rbacMapper.findAllPositions().stream()
                .map(position -> new PositionDetail(position.code(), position.name(),
                        position.description(), position.builtIn(), position.active(),
                        rbacMapper.findPositionPermissionsByCode(position.code())))
                .toList();
    }

    @Transactional
    public PositionDetail createPosition(CreatePositionRequest request) {
        String code = request.code().trim().toUpperCase();
        if (!code.matches("[A-Z0-9_]{2,64}")) {
            throw ApiException.badRequest("岗位编码需为 2—64 位大写字母、数字或下划线");
        }
        if (rbacMapper.countPosition(code) > 0) {
            throw ApiException.conflict("POSITION_EXISTS", "岗位编码已存在");
        }
        rbacMapper.insertPosition(code, request.name().trim(), request.description());
        List<String> permissions = request.permissions() == null ? List.of() : request.permissions();
        Set<String> unique = Set.copyOf(permissions);
        unique.forEach(rbacService::validatePermission);
        unique.forEach(permission -> rbacMapper.insertPositionPermission(code, permission));
        auditService.record("POSITION_CREATED", "POSITION", code,
                Map.of("name", request.name(), "permissions", unique));
        return positions().stream().filter(position -> position.code().equals(code)).findFirst()
                .orElseThrow();
    }

    @Transactional
    public PositionDetail updatePositionPermissions(String code, List<String> permissions) {
        rbacService.validatePosition(code);
        if (permissions == null) {
            throw ApiException.badRequest("权限列表不能为空");
        }
        Set<String> unique = Set.copyOf(permissions);
        unique.forEach(rbacService::validatePermission);
        rbacMapper.deletePositionPermissions(code);
        unique.forEach(permission -> rbacMapper.insertPositionPermission(code, permission));
        auditService.record("POSITION_PERMISSIONS_UPDATED", "POSITION", code,
                Map.of("permissions", unique));
        return positions().stream().filter(position -> position.code().equals(code)).findFirst()
                .orElseThrow();
    }

    public record PositionDetail(String code, String name, String description,
                                 boolean builtIn, boolean active, List<String> permissions) {
    }

    public record CreatePositionRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 64) String code,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 128) String name,
            @jakarta.validation.constraints.Size(max = 512) String description,
            List<String> permissions
    ) {
    }

    private AppUser requireUser(long id) {
        AppUser user = userMapper.findById(id);
        if (user == null) {
            throw ApiException.notFound("用户不存在");
        }
        return user;
    }

    private String validateRole(String role) {
        if (role == null || !ROLES.contains(role)) {
            throw ApiException.badRequest("角色必须是 ADMIN、PLANNER 或 OPERATOR");
        }
        return role;
    }

    private String validatePerson(String rawPersonCode, String role, List<String> positionCodes) {
        String personCode = rawPersonCode == null || rawPersonCode.isBlank()
                ? null : rawPersonCode.trim();
        // 纯现场操作员必须绑定人员档案（报工归属）；兼任检验、库房、经营层等职能账号
        // 可暂不绑定，但因此也无法以本人身份报工。
        boolean hasFunctionalPosition = positionCodes != null && !positionCodes.isEmpty();
        if ("OPERATOR".equals(role) && personCode == null && !hasFunctionalPosition) {
            throw ApiException.badRequest(
                    "操作员账号必须绑定人员档案才能按本人身份报工；若为不参与报工的职能岗位账号，请先兼任岗位包");
        }
        if (personCode != null && userMapper.countPerson(personCode) == 0) {
            throw ApiException.badRequest("绑定的人员档案不存在");
        }
        return personCode;
    }

    public record UserView(long id, String username, String displayName, String role,
                           String personCode, boolean active, LocalDateTime createdAt,
                           String dataScope, List<String> positions, Set<String> lineScopes,
                           Set<String> permissions, List<OverrideView> overrides) {
    }

    public record OverrideView(String permission, String effect) {
    }

    public record AuthorizationOptions(List<RbacMapper.NamedOption> lines,
                                       List<RbacMapper.NamedOption> people) {
    }

    public record OverrideRequest(String permission, String effect) {
    }

    public record CreateUserRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_.-]{3,64}",
                    message = "用户名需为 3—64 位字母、数字、点、下划线或短横线")
            String username,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 64) String displayName,
            @jakarta.validation.constraints.NotBlank String role,
            @jakarta.validation.constraints.Size(max = 32) String personCode,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(min = 8, max = 72) String password,
            List<String> positionCodes,
            String dataScope,
            List<String> lineScopes,
            List<OverrideRequest> overrides
    ) {
        public CreateUserRequest(String username, String displayName, String role,
                                 String personCode, String password) {
            this(username, displayName, role, personCode, password, null, null, null, null);
        }
    }

    public record UpdateUserRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 64) String displayName,
            @jakarta.validation.constraints.NotBlank String role,
            @jakarta.validation.constraints.Size(max = 32) String personCode,
            boolean active,
            List<String> positionCodes,
            String dataScope,
            List<String> lineScopes,
            List<OverrideRequest> overrides
    ) {
        public UpdateUserRequest(String displayName, String role, String personCode,
                                 boolean active) {
            this(displayName, role, personCode, active, null, null, null, null);
        }
    }

    public record ResetPasswordRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(min = 8, max = 72) String newPassword
    ) {
    }
}
