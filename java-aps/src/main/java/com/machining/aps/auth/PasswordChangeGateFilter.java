package com.machining.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.common.GlobalExceptionHandler.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * 强制改密闸门：must_change_password=1 的账号登录后，只允许访问自助改密相关接口
 * （CSRF、当前会话信息、改密、登出），其余请求一律拒绝，改密成功后由
 * {@code UPDATE app_user ... must_change_password=0} 自动放行。
 */
public class PasswordChangeGateFilter extends OncePerRequestFilter {
    private final ObjectMapper objectMapper;

    public PasswordChangeGateFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AppUserDetails details
                && details.mustChangePassword()
                && !isAllowed(request)) {
            if (request.getRequestURI().startsWith("/api/")) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setCharacterEncoding("UTF-8");
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                objectMapper.writeValue(response.getWriter(),
                        new ApiError("PASSWORD_CHANGE_REQUIRED", "首次登录或密码已重置，请先修改密码后再使用系统",
                                Map.of()));
                return;
            }
            response.sendRedirect("/login.html");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean isAllowed(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String method = request.getMethod();
        if ("/api/auth/csrf".equals(uri) || "/api/auth/logout".equals(uri)) {
            return true;
        }
        return "GET".equals(method) && "/api/auth/me".equals(uri)
                || "PUT".equals(method) && "/api/auth/password".equals(uri);
    }
}
