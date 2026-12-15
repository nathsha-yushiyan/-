package com.yimu.aps.auth;

import com.yimu.aps.audit.AuditService;
import com.yimu.aps.common.ApiException;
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

    private final AppUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserAdminService(AppUserMapper userMapper, PasswordEncoder passwordEncoder,
                            AuditService auditService) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    public List<UserView> users() {
        return userMapper.findAll().stream().map(UserView::from).toList();
    }

    @Transactional
    public UserView create(CreateUserRequest request) {
        String username = request.username().trim();
        String role = validateRole(request.role());
        String personCode = validatePerson(request.personCode(), role);
        if (userMapper.countByUsername(username) > 0) {
            throw ApiException.conflict("USERNAME_EXISTS", "用户名已存在");
        }
        userMapper.insert(username, passwordEncoder.encode(request.password()),
                request.displayName().trim(), role, personCode);
        AppUser created = userMapper.findByUsername(username);
        auditService.record("USER_CREATED", "USER", created.id(),
                Map.of("username", username, "role", role));
        return UserView.from(created);
    }

    @Transactional
    public UserView update(long id, UpdateUserRequest request) {
        AppUser existing = requireUser(id);
        String role = validateRole(request.role());
        String personCode = validatePerson(request.personCode(), role);
        Long currentId = CurrentUser.details().map(AppUserDetails::id).orElse(null);
        if (Long.valueOf(id).equals(currentId)
                && (!request.active() || !"ADMIN".equals(role))) {
            throw ApiException.conflict("SELF_LOCKOUT",
                    "不能停用当前登录账号，也不能移除自己的管理员角色");
        }
        int changed = userMapper.updateProfile(id, request.displayName().trim(),
                role, personCode, request.active());
        if (changed != 1) {
            throw new IllegalStateException("User profile update did not affect exactly one row");
        }
        auditService.record("USER_UPDATED", "USER", id,
                Map.of("username", existing.username(), "role", role, "active", request.active()));
        return UserView.from(requireUser(id));
    }

    @Transactional
    public Map<String, Boolean> resetPassword(long id, ResetPasswordRequest request) {
        AppUser existing = requireUser(id);
        userMapper.updatePassword(id, passwordEncoder.encode(request.newPassword()));
        auditService.record("USER_PASSWORD_RESET", "USER", id,
                Map.of("username", existing.username()));
        return Map.of("changed", true);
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

    private String validatePerson(String rawPersonCode, String role) {
        String personCode = rawPersonCode == null || rawPersonCode.isBlank()
                ? null : rawPersonCode.trim();
        if ("OPERATOR".equals(role) && personCode == null) {
            throw ApiException.badRequest("操作员账号必须绑定人员档案，才能按本人身份报工");
        }
        if (personCode != null && userMapper.countPerson(personCode) == 0) {
            throw ApiException.badRequest("绑定的人员档案不存在");
        }
        return personCode;
    }

    public record UserView(long id, String username, String displayName, String role,
                           String personCode, boolean active, LocalDateTime createdAt) {
        static UserView from(AppUser user) {
            return new UserView(user.id(), user.username(), user.displayName(), user.role(),
                    user.personCode(), user.active(), user.createdAt());
        }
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
            @jakarta.validation.constraints.Size(min = 8, max = 72) String password
    ) {
    }

    public record UpdateUserRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 64) String displayName,
            @jakarta.validation.constraints.NotBlank String role,
            @jakarta.validation.constraints.Size(max = 32) String personCode,
            boolean active
    ) {
    }

    public record ResetPasswordRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(min = 8, max = 72) String newPassword
    ) {
    }
}
