package com.machining.aps.quality;

import com.machining.aps.common.ApiException;
import com.machining.aps.settings.SettingsService;
import com.machining.aps.settings.SystemSettingMapper;
import org.springframework.stereotype.Component;

/**
 * Shared first-article gate for good-quantity work reports. There is deliberately no
 * role-based override and no exemption: every caller, including ADMIN, takes this path.
 */
@Component
public class FirstArticleGate {
    public static final String SETTING_KEY = "quality.first_article_gate";
    public static final String SLA_MINUTES_KEY = "quality.first_article_sla_minutes";
    public static final String SLA_BLOCK_KEY = "quality.first_article_sla_block";

    private final QualityMapper qualityMapper;
    private final SystemSettingMapper settingMapper;
    private final SettingsService settingsService;

    public FirstArticleGate(QualityMapper qualityMapper, SystemSettingMapper settingMapper,
                            SettingsService settingsService) {
        this.qualityMapper = qualityMapper;
        this.settingMapper = settingMapper;
        this.settingsService = settingsService;
    }

    public void checkGoodReport(long orderOperationId, long lotId,
                                boolean firstArticleRequired, int goodQty) {
        if (goodQty <= 0 || !firstArticleRequired || !gateEnabled()) {
            return;
        }
        if (qualityMapper.countPassedFirstArticle(orderOperationId, lotId) == 0) {
            throw ApiException.conflict("FIRST_ARTICLE_REQUIRED",
                    "该批次工序要求首件检验 PASS；首件不合格时请登记重检，PASS 前不能提交合格数量。"
                            + "仅报废数量的报工不受此限制");
        }
        // #60：SLA 阻断默认关闭（只预警）。开启后，超过 SLA 才判定 PASS 的首件不予放行，
        // 必须在 SLA 时长内重新首件合格，避免“占机数小时后补一个合格首件即批产”。
        if (slaBlockEnabled()) {
            int slaMinutes = settingsService.getInt(SLA_MINUTES_KEY, 60);
            if (slaMinutes > 0
                    && qualityMapper.countTimelyPassedFirstArticle(orderOperationId, lotId, slaMinutes) == 0) {
                throw ApiException.conflict("FIRST_ARTICLE_SLA_OVERDUE",
                        "首件检验超过 " + slaMinutes + " 分钟 SLA 才判定 PASS；按当前设置该首件无效，"
                                + "请重新登记首件并在 SLA 内判定合格后再批量报工");
            }
        }
    }

    private boolean gateEnabled() {
        String value = settingMapper.findValue(SETTING_KEY);
        return value == null || Boolean.parseBoolean(value);
    }

    private boolean slaBlockEnabled() {
        return settingsService.getBoolean(SLA_BLOCK_KEY, false);
    }
}
