package com.yimu.aps.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yimu.aps.auth.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;

@Service
public class AuditService {
    private final AuditMapper auditMapper;
    private final ObjectMapper objectMapper;

    public AuditService(AuditMapper auditMapper, ObjectMapper objectMapper) {
        this.auditMapper = auditMapper;
        this.objectMapper = objectMapper;
    }

    public void record(String action, String entityType, Object entityId, Map<String, ?> detail) {
        auditMapper.insert(CurrentUser.idOrNull(), action, entityType,
                entityId == null ? null : String.valueOf(entityId), toJson(detail), currentIp());
    }

    public void recordLoginFailure(String username) {
        auditMapper.insert(null, "LOGIN_FAILED", "AUTH", username,
                toJson(Map.of("username", username == null ? "" : username)), currentIp());
    }

    public void recordWithActor(Long actorUserId, String action, String entityType,
                                Object entityId, Map<String, ?> detail) {
        auditMapper.insert(actorUserId, action, entityType,
                entityId == null ? null : String.valueOf(entityId), toJson(detail), currentIp());
    }

    public java.util.List<AuditView> recent(String entityType, Long actorUserId, int limit) {
        return auditMapper.selectRecent(entityType, actorUserId, Math.max(1, Math.min(limit, 500)));
    }

    private String toJson(Map<String, ?> detail) {
        if (detail == null || detail.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    private String currentIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return request.getRemoteAddr();
        }
        return null;
    }
}
