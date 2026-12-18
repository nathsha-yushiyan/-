package com.machining.aps.alert;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 预警模块共用的纯文本/时间工具：级别常量、alertKey 时间片段、
 * 「剩余/已逾期/xx前」等口语化时间标签。无状态、无 Spring 依赖，方便单独单测。
 */
final class AlertTexts {

    static final String CRITICAL = "CRITICAL";
    static final String WARNING = "WARNING";
    static final String INFO = "INFO";

    private static final DateTimeFormatter KEY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private AlertTexts() {
    }

    static int severityRank(String severity) {
        if (CRITICAL.equals(severity)) {
            return 0;
        }
        if (WARNING.equals(severity)) {
            return 1;
        }
        return 2;
    }

    static boolean matchesKeyword(AlertCandidate candidate, String keyword) {
        String[] fields = {candidate.title, candidate.message, candidate.productionNo, candidate.customerOrderNo,
                candidate.equipmentCode, candidate.equipmentName, candidate.lineName, candidate.alertKey};
        for (String field : fields) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    static String keyTime(LocalDateTime at) {
        return at == null ? "NA" : KEY_TIME.format(at);
    }

    static String display(LocalDateTime at) {
        return at == null ? "-" : DISPLAY_TIME.format(at);
    }

    static String dueLabel(LocalDateTime at, LocalDateTime now) {
        if (at == null) {
            return "";
        }
        if (!at.isAfter(now)) {
            Duration elapsed = Duration.between(at, now);
            return elapsed.isZero() ? "已到期" : "已逾期 " + humanDuration(elapsed);
        }
        return "剩余 " + humanDuration(Duration.between(now, at));
    }

    static String agoLabel(LocalDateTime at, LocalDateTime now) {
        if (at == null || at.isAfter(now)) {
            return "";
        }
        Duration elapsed = Duration.between(at, now);
        return elapsed.isZero() ? "刚刚" : humanDuration(elapsed) + "前";
    }

    static String humanDuration(Duration duration) {
        long minutes = Math.max(1, Math.abs(duration.toMinutes()));
        long days = minutes / 1440;
        long hours = (minutes % 1440) / 60;
        long mins = minutes % 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append("天");
        }
        if (hours > 0) {
            sb.append(hours).append("小时");
        }
        if (days == 0 && mins > 0) {
            sb.append(mins).append("分钟");
        }
        return sb.length() == 0 ? "不足1分钟" : sb.toString();
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    static String nonEmpty(String value, String fallback) {
        return isBlank(value) ? fallback : value;
    }

    static String nonNull(String value) {
        return value == null ? "" : value;
    }

    static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    static Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
