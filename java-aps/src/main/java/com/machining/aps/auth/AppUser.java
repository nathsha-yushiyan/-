package com.machining.aps.auth;

import java.time.LocalDateTime;

public record AppUser(
        long id,
        String username,
        String passwordHash,
        String displayName,
        String role,
        String personCode,
        boolean active,
        boolean mustChangePassword,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
