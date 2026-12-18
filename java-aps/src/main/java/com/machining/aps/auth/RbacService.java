package com.machining.aps.auth;

import com.machining.aps.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class RbacService {
    private final RbacMapper mapper;
    private final AppUserMapper userMapper;

    public RbacService(RbacMapper mapper, AppUserMapper userMapper) {
        this.mapper = mapper;
        this.userMapper = userMapper;
    }

    public PermissionState load(AppUser user) {
        Set<String> permissions = new HashSet<>(mapper.findRolePermissions(user.role()));
        permissions.addAll(mapper.findPositionPermissions(user.id()));
        for (RbacMapper.PermissionOverrideRow override : mapper.findOverrides(user.id())) {
            if ("ALLOW".equals(override.effect())) {
                permissions.add(override.code());
            } else if ("DENY".equals(override.effect())) {
                permissions.remove(override.code());
            }
        }
        List<String> positions = mapper.findUserPositions(user.id());
        List<String> lines = mapper.findLineScopes(user.id());
        String scope = userMapper.findDataScope(user.id());
        if (scope == null) {
            scope = "OPERATOR".equals(user.role()) ? "SELF" : "ALL";
        }
        return new PermissionState(Set.copyOf(permissions), List.copyOf(positions),
                Set.copyOf(lines), scope);
    }

    public void validatePosition(String code) {
        if (code == null || mapper.countPosition(code) == 0) {
            throw ApiException.badRequest("岗位包不存在或已停用：" + code);
        }
    }

    public void validatePermission(String code) {
        if (code == null || mapper.countPermission(code) == 0) {
            throw ApiException.badRequest("权限项不存在：" + code);
        }
    }

    public void validateLine(String code) {
        if (code == null || mapper.countLine(code) == 0) {
            throw ApiException.badRequest("授权产线不存在：" + code);
        }
    }

    public boolean canAccessLine(AppUserDetails user, String lineCode) {
        String scope = user.dataScope();
        if ("ALL".equals(scope)) {
            return true;
        }
        if (lineCode == null) {
            return false;
        }
        return ("LINE".equals(scope) || "LINE_SELF".equals(scope))
                && user.lineCodes().contains(lineCode);
    }

    public boolean canViewAllReports(AppUserDetails user) {
        return user.hasPermission("report:view-all")
                && !"SELF".equals(user.dataScope());
    }

    public record PermissionState(Set<String> permissions, List<String> positions,
                                  Set<String> lineCodes, String dataScope) {
        public PermissionState {
            permissions = Set.copyOf(permissions);
            positions = List.copyOf(positions);
            lineCodes = Set.copyOf(lineCodes);
        }
    }
}
