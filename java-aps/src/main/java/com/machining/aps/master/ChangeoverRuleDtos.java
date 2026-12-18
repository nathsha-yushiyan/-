package com.machining.aps.master;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 换型矩阵（changeover_rule）维护用 DTO。
 * 规则只停用、不物理删除，避免历史排产快照失去解释依据。
 */
public final class ChangeoverRuleDtos {
    private ChangeoverRuleDtos() {
    }

    public record RuleView(
            long id,
            String fromFamily,
            String toFamily,
            int changeoverMinutes,
            boolean active
    ) {
    }

    public record RuleRequest(
            @NotBlank(message = "请填写原准备族")
            @Size(max = 64, message = "准备族编号最长 64 个字符")
            String fromFamily,
            @NotBlank(message = "请填写目标准备族")
            @Size(max = 64, message = "准备族编号最长 64 个字符")
            String toFamily,
            @NotNull(message = "请填写换型分钟数")
            @Max(value = 100_000, message = "换型分钟数超出合理范围")
            Integer changeoverMinutes,
            Boolean active
    ) {
    }
}
