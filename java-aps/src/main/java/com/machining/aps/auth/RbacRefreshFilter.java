package com.machining.aps.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Reloads account active state and effective permissions on each authenticated request. */
public class RbacRefreshFilter extends OncePerRequestFilter {
    private final AppUserMapper userMapper;
    private final RbacService rbacService;

    public RbacRefreshFilter(AppUserMapper userMapper, RbacService rbacService) {
        this.userMapper = userMapper;
        this.rbacService = rbacService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AppUserDetails current) {
            AppUser user = userMapper.findById(current.id());
            if (user == null || !user.active()) {
                SecurityContextHolder.clearContext();
            } else {
                AppUserDetails refreshed = new AppUserDetails(user, rbacService.load(user));
                UsernamePasswordAuthenticationToken token =
                        UsernamePasswordAuthenticationToken.authenticated(refreshed, null,
                                refreshed.getAuthorities());
                token.setDetails(authentication.getDetails());
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(token);
                SecurityContextHolder.setContext(context);
            }
        }
        filterChain.doFilter(request, response);
    }
}
