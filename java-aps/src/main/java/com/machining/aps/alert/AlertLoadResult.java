package com.machining.aps.alert;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

/**
 * 一次预警加载的汇总：候选列表 + 读取失败的来源 + 来源提示语。
 * 某个来源（如外协表）读取异常时，只把该来源标记为不可用，
 * 不影响其他来源的预警——对应预警页「来源状态」面板。
 */
final class AlertLoadResult {

    final List<AlertCandidate> candidates = new ArrayList<>();
    final Set<String> unavailable = new HashSet<>();
    final Map<String, String> notices = new HashMap<>();
}
