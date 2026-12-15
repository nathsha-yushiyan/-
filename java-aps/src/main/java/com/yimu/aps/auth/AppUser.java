package com.yimu.aps.auth;

import java.time.LocalDateTime;

public record AppUser(
        long id,
        String username,
        String passwordHash,
        String displayName,
        String role,
        String personCode,
        boolean active,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
