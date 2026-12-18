package com.machining.aps.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

public final class CurrentUser {
    private CurrentUser() {
    }

    public static Optional<AppUserDetails> details() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AppUserDetails details)) {
            return Optional.empty();
        }
        return Optional.of(details);
    }

    public static Long idOrNull() {
        return details().map(AppUserDetails::id).orElse(null);
    }

    public static String usernameOrNull() {
        return details().map(AppUserDetails::getUsername).orElse(null);
    }
}
