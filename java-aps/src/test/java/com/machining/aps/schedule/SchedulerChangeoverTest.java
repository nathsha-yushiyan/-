package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.SchedulingOptions;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulerChangeoverTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);

    /** 关闭换型（默认）时，两任务紧贴连排，B 为 5 小时纯加工窗口。 */
    @Test
    void disabledFlagKeepsContiguousScheduleWithoutExtraTime() {
        ScheduleResult result = schedule(1, false, Map.of());

        ScheduledTask b = task(result, "CO-B");
        assertThat(b.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 18, 0));
        assertThat(b.durationMinutes()).isEqualTo(300);
        assertThat(b.standardDurationMinutes()).isEqualTo(300);
    }

    /** F1→F2 规则 120 分钟：B 的占用窗口变为 300+120=420 分钟，纯加工时长仍为 300。 */
    @Test
    void enabledFlagAddsRuleMinutesWhenFamilyChanges() {
        ScheduleResult result = schedule(1, true, Map.of("F1|F2", 120));

        ScheduledTask b = task(result, "CO-B");
        assertThat(b.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 20, 0));
        assertThat(b.durationMinutes()).isEqualTo(420);
        assertThat(b.standardDurationMinutes()).isEqualTo(300);
    }

    /** 同准备族连排不加时。 */
    @Test
    void sameFamilyConsecutiveTasksCostNoExtraTime() {
        ScheduleResult result = schedule(1, true, Map.of("F1|F2", 120), "F1", "F1");

        ScheduledTask b = task(result, "CO-B");
        assertThat(b.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 18, 0));
        assertThat(b.durationMinutes()).isEqualTo(300);
    }

    /** 启用换型但没有匹配规则时，行为与关闭一致。 */
    @Test
    void enabledWithoutMatchingRuleAddsNoExtraTime() {
        ScheduleResult result = schedule(1, true, Map.of("F1|F3", 90));

        ScheduledTask b = task(result, "CO-B");
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 18, 0));
        assertThat(b.durationMinutes()).isEqualTo(300);
    }

    /** 空待机替代机没有换型成本时，B 自然排到替代机，证明换型只通过窗口成本起作用。 */
    @Test
    void emptyAlternativeMachineIsPreferredWhenChangeoverMakesBusyMachineLater() {
        ScheduleResult result = schedule(2, true, Map.of("F1|F2", 120));

        ScheduledTask a = task(result, "CO-A");
        ScheduledTask b = task(result, "CO-B");
        assertThat(a.machineCode()).isEqualTo("M1");
        assertThat(b.machineCode()).isEqualTo("M2");
        // B 是独立订单、最早可开工时间为 NOW；空机 M2 无换型成本，立刻开工。
        assertThat(b.startAt()).isEqualTo(NOW);
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.durationMinutes()).isEqualTo(300);
    }

    private static ScheduledTask task(ScheduleResult result, String orderKey) {
        return result.tasks().stream()
                .filter(task -> orderKey.equals(task.orderKey()))
                .findFirst().orElseThrow();
    }

    private static ScheduleResult schedule(int machineCount, boolean changeoverEnabled,
                                           Map<String, Integer> rules) {
        return schedule(machineCount, changeoverEnabled, rules, "F1", "F2");
    }

    private static ScheduleResult schedule(int machineCount, boolean changeoverEnabled,
                                           Map<String, Integer> rules,
                                           String familyA, String familyB) {
        List<Machine> machines = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Machine("M" + index, "换型测试机 " + index, "MILL",
                        "虚拟规格", "medium", List.of("L1"), 0, 1, Map.of(), Map.of()))
                .toList();
        List<Person> people = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Person("P" + index, "换型测试人员 " + index,
                        Set.of("M" + index)))
                .toList();

        Operation opA = new Operation(10, "首件工序", "MILL", 0, 30, 10, 0,
                false, false, null, null, null, 0,
                familyA, null, null, "INTERNAL", false, false, 0, null);
        Operation opB = new Operation(10, "后件工序", "MILL", 0, 30, 10, 0,
                false, false, null, null, null, 0,
                familyB, null, null, "INTERNAL", false, false, 0, null);
        Order orderA = new Order(1, "CO-A", "换型件 A", "R-CO", "L1",
                NOW.plusHours(10), NOW.minusDays(2), NOW, "medium", true, true,
                List.of(opA), 101, "L01", NOW.plusHours(10),
                null, "NORMAL", 0);
        Order orderB = new Order(2, "CO-B", "换型件 B", "R-CO", "L1",
                NOW.plusDays(1), NOW.minusDays(1), NOW, "medium", true, true,
                List.of(opB), 102, "L01", NOW.plusDays(1),
                null, "NORMAL", 0);

        ScheduleInput input = new ScheduleInput(NOW, 30, 2, machines, people,
                List.of(orderA, orderB), List.of(), List.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12))),
                Map.of("MILL", List.of("MILL")),
                new SchedulingOptions("DUE_DATE", false, 0, true, 3),
                List.of(), List.of(), changeoverEnabled, Map.copyOf(rules));
        return Scheduler.schedule(input);
    }
}
