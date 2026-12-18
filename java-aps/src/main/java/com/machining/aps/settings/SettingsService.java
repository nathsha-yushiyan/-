package com.machining.aps.settings;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class SettingsService {
    private static final Set<String> PRIORITY_POLICIES =
            Set.of("DUE_DATE", "CUSTOMER_LEVEL", "URGENT_APPROVED", "COMBINED");
    private static final Set<String> PUBLIC_KEYS = Set.of(
            "scheduler.warning_days", "scheduler.urgent_days",
            "scheduler.preparation_days", "approval.enabled",
            "quality.first_article_gate", "board.refresh_seconds",
            "quality.first_article_sla_minutes", "quality.first_article_sla_block",
            "quality.iqc_sla_minutes",
            "delivery.default_buffer_minutes");

    private final SystemSettingMapper mapper;
    private final AuditService auditService;

    public SettingsService(SystemSettingMapper mapper, AuditService auditService) {
        this.mapper = mapper;
        this.auditService = auditService;
    }

    public List<SystemSettingMapper.SettingView> all() {
        return mapper.findAll();
    }

    public Map<String, String> publicSettings() {
        Map<String, String> result = new LinkedHashMap<>();
        for (SystemSettingMapper.SettingView setting : mapper.findAll()) {
            if (PUBLIC_KEYS.contains(setting.key())) {
                result.put(setting.key(), setting.value());
            }
        }
        return result;
    }

    public String getString(String key, String fallback) {
        String value = mapper.findValue(key);
        return value == null ? fallback : value;
    }

    public boolean getBoolean(String key, boolean fallback) {
        String value = mapper.findValue(key);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    public int getInt(String key, int fallback) {
        String value = mapper.findValue(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    @Transactional
    public List<SystemSettingMapper.SettingView> update(Map<String, String> changes) {
        if (changes == null || changes.isEmpty()) {
            throw ApiException.badRequest("没有需要保存的设置");
        }
        for (Map.Entry<String, String> change : changes.entrySet()) {
            SystemSettingMapper.SettingView definition = mapper.findByKey(change.getKey());
            if (definition == null) {
                throw ApiException.badRequest("未知设置项：" + change.getKey());
            }
            String value = validate(definition, change.getValue());
            int updated = mapper.updateValue(change.getKey(), value, CurrentUser.idOrNull());
            if (updated != 1) {
                throw new IllegalStateException("Setting update did not affect one row");
            }
        }
        auditService.record("SYSTEM_SETTINGS_UPDATED", "SYSTEM_SETTING", null,
                Map.of("keys", changes.keySet()));
        return all();
    }

    private static String validate(SystemSettingMapper.SettingView definition, String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw ApiException.badRequest("设置项 " + definition.key() + " 不能为空");
        }
        String value = rawValue.trim();
        switch (definition.valueType()) {
            case "BOOLEAN" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    throw ApiException.badRequest("布尔设置只能是 true 或 false：" + definition.key());
                }
                return value.toLowerCase();
            }
            case "NUMBER" -> {
                final int number;
                try {
                    number = Integer.parseInt(value);
                } catch (NumberFormatException exception) {
                    throw ApiException.badRequest("数字设置格式不正确：" + definition.key());
                }
                int max = "quality.retention_years".equals(definition.key()) ? 20
                        : "performance.async_order_threshold".equals(definition.key()) ? 1_000_000
                        : 3650;
                int min = "board.refresh_seconds".equals(definition.key()) ? 5 : 0;
                if (number < min || number > max) {
                    throw ApiException.badRequest("设置项 " + definition.key()
                            + " 必须在 " + min + "—" + max + " 之间");
                }
                return Integer.toString(number);
            }
            case "STRING" -> {
                if ("scheduler.priority_policy".equals(definition.key())
                        && !PRIORITY_POLICIES.contains(value)) {
                    throw ApiException.badRequest("不支持的优先级策略：" + value);
                }
                if (value.length() > 1024) {
                    throw ApiException.badRequest("设置值过长");
                }
                return value;
            }
            default -> throw ApiException.badRequest("不支持的设置类型：" + definition.valueType());
        }
    }
}
