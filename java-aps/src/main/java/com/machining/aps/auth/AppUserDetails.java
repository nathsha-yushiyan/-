package com.machining.aps.auth;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public class AppUserDetails implements UserDetails {
    private final AppUser user;
    private final Set<String> permissions;
    private final List<String> positionCodes;
    private final Set<String> lineCodes;
    private final String dataScope;

    /** Compatibility constructor for unit tests and pre-RBAC callers. */
    public AppUserDetails(AppUser user) {
        this(user, Set.of(), List.of(), Set.of(),
                "OPERATOR".equals(user.role()) ? "SELF" : "ALL");
    }

    public AppUserDetails(AppUser user, RbacService.PermissionState state) {
        this(user, state.permissions(), state.positions(), state.lineCodes(), state.dataScope());
    }

    public AppUserDetails(AppUser user, Set<String> permissions, List<String> positionCodes,
                          Set<String> lineCodes, String dataScope) {
        this.user = user;
        this.permissions = Set.copyOf(permissions);
        this.positionCodes = List.copyOf(positionCodes);
        this.lineCodes = Set.copyOf(lineCodes);
        this.dataScope = dataScope;
    }

    public AppUserDetails withUser(AppUser refreshed) {
        return new AppUserDetails(refreshed, permissions, positionCodes, lineCodes, dataScope);
    }

    public AppUser user() {
        return user;
    }

    public long id() {
        return user.id();
    }

    public String personCode() {
        return user.personCode();
    }

    public String role() {
        return user.role();
    }

    public boolean mustChangePassword() {
        return user.mustChangePassword();
    }

    public Set<String> permissions() {
        return permissions;
    }

    public List<String> positionCodes() {
        return positionCodes;
    }

    public Set<String> lineCodes() {
        return lineCodes;
    }

    public String dataScope() {
        return dataScope;
    }

    public boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + user.role()));
        permissions.forEach(permission ->
                authorities.add(new SimpleGrantedAuthority("PERM_" + permission)));
        return List.copyOf(authorities);
    }

    @Override
    public String getPassword() {
        return user.passwordHash();
    }

    @Override
    public String getUsername() {
        return user.username();
    }

    @Override
    public boolean isEnabled() {
        return user.active();
    }
}
