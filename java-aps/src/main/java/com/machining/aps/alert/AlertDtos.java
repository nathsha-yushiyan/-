package com.machining.aps.alert;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public final class AlertDtos {
    private AlertDtos() {
    }

    public record AlertItem(
            String alertKey,
            String type,
            String category,
            String severity,
            String title,
            String message,
            Long orderId,
            String productionNo,
            String customerOrderNo,
            String equipmentCode,
            String equipmentName,
            String lineCode,
            String lineName,
            LocalDateTime occurredAt,
            String timeLabel,
            String link,
            boolean acknowledged,
            String acknowledgedByName,
            LocalDateTime acknowledgedAt,
            boolean handled,
            String handlingLabel,
            String source
    ) {
    }

    public record SourceStatus(
            String source,
            String label,
            boolean available,
            int alertCount,
            String reason
    ) {
    }

    public record Summary(
            long totalOpen,
            long criticalOpen,
            long warningOpen,
            long infoOpen,
            long acknowledged,
            long matched,
            int returned,
            boolean truncated,
            Map<String, Long> openByCategory
    ) {
    }

    public record LineOption(String code, String name, String shortName) {
    }

    public record AlertView(
            List<AlertItem> items,
            Summary summary,
            List<SourceStatus> sources,
            List<LineOption> lines,
            Map<String, String> categories,
            int urgentDays,
            int warningDays,
            boolean acknowledgementAvailable,
            String acknowledgementNotice,
            LocalDateTime generatedAt
    ) {
    }

    public record AcknowledgeRequest(String alertKey) {
    }

    public record AcknowledgeResult(
            String alertKey,
            boolean acknowledged,
            LocalDateTime acknowledgedAt,
            String acknowledgedByName,
            String message
    ) {
    }
}
