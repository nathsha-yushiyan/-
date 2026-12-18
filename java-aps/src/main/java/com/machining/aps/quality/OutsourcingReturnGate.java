package com.machining.aps.quality;

import com.machining.aps.common.ApiException;
import com.machining.aps.settings.SystemSettingMapper;
import org.springframework.stereotype.Component;

/**
 * 外协回厂复检门：外协单验收闭环前必须存在 PASS 的回厂复检，
 * 或 CONDITIONAL_PASS 且已作让步接收(CONCESSION)处置。无角色豁免，ADMIN 同样受限。
 */
@Component
public class OutsourcingReturnGate {
    public static final String SETTING_KEY = "quality.outsourcing_return_gate";

    private final QualityMapper qualityMapper;
    private final SystemSettingMapper settingMapper;

    public OutsourcingReturnGate(QualityMapper qualityMapper, SystemSettingMapper settingMapper) {
        this.qualityMapper = qualityMapper;
        this.settingMapper = settingMapper;
    }

    public void checkAcceptance(long outsourcingOrderId) {
        if (!gateEnabled()) {
            return;
        }
        if (qualityMapper.countPassedOutsourcingReturn(outsourcingOrderId) == 0) {
            throw ApiException.conflict("OUTSOURCING_RETURN_INSPECTION_REQUIRED",
                    "外协件回厂复检未 PASS（或未让步接收），不能登记验收；"
                            + "请先登记回厂复检结论并完成处置");
        }
    }

    private boolean gateEnabled() {
        String value = settingMapper.findValue(SETTING_KEY);
        return value == null || Boolean.parseBoolean(value);
    }
}
