package com.machining.aps.audit;

import java.time.LocalDateTime;

public record AuditView(
        long id,
        Long actorUserId,
        String actorName,
        String actorUsername,
        String action,
        String entityType,
        String entityId,
        String detailJson,
        String ipAddress,
        LocalDateTime createdAt
) {
}
