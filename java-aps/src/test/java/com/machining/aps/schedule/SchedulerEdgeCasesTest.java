package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.SchedulingOptions;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 排产引擎边界场景纯单测：不启动 Spring，直接喂构造好的领域模型。 */
class SchedulerEdgeCasesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);

    /** 11 件拆两台：余数必须分给前面的分片（6/5），而不是凭空丢件或凑成 5/5。 */
    @Test
    void oddSplitQuantityAllocatesRemainderToEarlierPart() {
        ScheduleResult result = splitScenario(11);

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(2);
        assertThat(firstOperation).extracting(ScheduledTask::allocatedQty)
                .containsExactlyInAnyOrder(6, 5);
        assertThat(firstOperation).extracting(ScheduledTask::machineCode)
                .doesNotHaveDuplicates();
        assertThat(firstOperation).allSatisfy(task -> assertThat(task.qty()).isEqualTo(11));
        // 6 件 = 60 准备 + 360 加工 = 420 分钟；5 件 = 360 分钟。
        assertThat(firstOperation).extracting(ScheduledTask::durationMinutes)
                .containsExactlyInAnyOrder(420, 360);
        assertThat(result.metrics().late()).isZero();
    }

    /** 整单能按时完成时不允许为拆而拆：仍然只有一张完整工单。 */
    @Test
    void noSplitWhenFullLotAlreadyMeetsDeadline() {
        Operation operation = new Operation(10, "加工", "MILL", 0, 30, 10, 0,
                false, false, null, null);
        Order order = order("EDGE-NOSPLIT", NOW.plusDays(1), NOW, List.of(operation));
        ScheduleResult result = schedule(List.of(order), 2, true, List.of(), Map.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12))));

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(1);
        ScheduledTask only = firstOperation.getFirst();
        assertThat(only.splitNo()).isZero();
        assertThat(only.allocatedQty()).isEqualTo(10);
        assertThat(only.machineCode()).isEqualTo("M1");
    }

    /** 换型规则有方向：只配 F2|F1 时，实际顺序 F1→F2 不产生换型时间。 */
    @Test
    void changeoverRuleIsDirectional() {
        ScheduleResult result = changeoverScenario(Map.of("F2|F1", 120), "F1", "F2");

        ScheduledTask second = task(result, "EDGE-CO-B");
        assertThat(second.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(second.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 18, 0));
        assertThat(second.durationMinutes()).isEqualTo(300);
    }

    /** 三个准备族连续切换：F1→F2 加 60 分钟，F2→F3 加 90 分钟，逐段累计。 */
    @Test
    void changeoverAppliesToEveryFamilyTransition() {
        ScheduleResult result = changeoverScenario(
                Map.of("F1|F2", 60, "F2|F3", 90), "F1", "F2", "F3");

        ScheduledTask a = task(result, "EDGE-CO-A");
        ScheduledTask b = task(result, "EDGE-CO-B");
        ScheduledTask c = task(result, "EDGE-CO-C");
        assertThat(a.startAt()).isEqualTo(NOW);
        assertThat(a.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 13, 0));
        assertThat(b.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 19, 0));
        assertThat(b.durationMinutes()).isEqualTo(360);
        assertThat(c.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 19, 0));
        assertThat(c.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 15, 1, 30));
        assertThat(c.durationMinutes()).isEqualTo(390);
    }

    /** 未到可开工时间（物料/齐套时间）的任务不能提前排上。 */
    @Test
    void futureReadyAtDelaysTaskStart() {
        Operation operation = new Operation(10, "加工", "MILL", 0, 60, 4, 0,
                false, false, null, null);
        Order order = order("EDGE-READY", NOW.plusDays(1), NOW.plusHours(2), List.of(operation));
        ScheduleResult result = schedule(List.of(order), 1, false, List.of(), Map.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12))));

        ScheduledTask task = task(result, "EDGE-READY");
        assertThat(task.startAt()).isEqualTo(NOW.plusHours(2));
        assertThat(task.endAt()).isEqualTo(NOW.plusHours(6));
    }

    /** 机床 9:00-12:00 故障：4 小时任务不能被塞进 8:00-9:00 的空档，顺延到 12:00。 */
    @Test
    void downtimePushesTaskToNextAvailableWindow() {
        Operation operation = new Operation(10, "加工", "MILL", 0, 60, 4, 0,
                false, false, null, null);
        Order order = order("EDGE-DOWN", NOW.plusDays(1), NOW, List.of(operation));
        ResourceInterval failure = new ResourceInterval(
                "M1", NOW.plusHours(1), NOW.plusHours(4), "虚拟故障");
        ScheduleResult result = schedule(List.of(order), 1, false,
                List.of(failure), Map.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12))));

        ScheduledTask task = task(result, "EDGE-DOWN");
        assertThat(task.startAt()).isEqualTo(NOW.plusHours(4));
        assertThat(task.endAt()).isEqualTo(NOW.plusHours(8));
    }

    /** 外协工序不占设备/人员、按外协周期排时间，后工序必须等外协回来再开工。 */
    @Test
    void outsourcedOperationConsumesLeadDaysAndDelaysNextOperation() {
        Operation outsource = new Operation(10, "外协", "MILL", 0, 0, 1, 0,
                false, false, null, null, null, 0,
                null, null, null, "OUTSOURCING", false, false, 0, new BigDecimal("1"));
        Operation internal = new Operation(20, "回厂加工", "MILL", 0, 60, 1, 0,
                false, false, null, null);
        Order order = order("EDGE-OUT", NOW.plusDays(3), NOW, List.of(outsource, internal));
        ScheduleResult result = schedule(List.of(order), 1, false, List.of(), Map.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12)),
                        new WorkWindow(NOW.plusDays(1), NOW.plusDays(1).plusHours(12))));

        ScheduledTask outside = tasks(result, 0).getFirst();
        assertThat(outside.machineCode()).isNull();
        assertThat(outside.personCode()).isNull();
        assertThat(outside.startAt()).isEqualTo(NOW);
        assertThat(outside.endAt()).isEqualTo(NOW.plusDays(1));

        ScheduledTask inside = tasks(result, 1).getFirst();
        assertThat(inside.machineCode()).isEqualTo("M1");
        assertThat(inside.startAt()).isEqualTo(NOW.plusDays(1));
        assertThat(inside.endAt()).isEqualTo(NOW.plusDays(1).plusHours(1));
    }

    private static List<ScheduledTask> tasks(ScheduleResult result, int opIndex) {
        return result.tasks().stream().filter(task -> task.opIndex() == opIndex).toList();
    }

    private static ScheduledTask task(ScheduleResult result, String orderKey) {
        return result.tasks().stream()
                .filter(task -> orderKey.equals(task.orderKey()))
                .findFirst().orElseThrow();
    }

    private static ScheduleResult splitScenario(int qty) {
        Operation first = new Operation(10, "首工序", "MILL", 60, 60, qty, 0,
                false, false, null, null);
        Operation second = new Operation(20, "后工序", "MILL", 0, 10, qty, 0,
                false, false, null, null);
        LocalDateTime due = LocalDateTime.of(2026, 12, 14, 17, 0);
        Order order = new Order(1, "EDGE-SPLIT", "虚拟拆分件", "R-EDGE", "L1",
                due, NOW.minusDays(1), NOW, "medium", true, true,
                List.of(first, second), 101, "L01", due, null, "NORMAL", 0);
        return schedule(List.of(order), 2, true, List.of(), Map.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(12))));
    }

    private static ScheduleResult changeoverScenario(Map<String, Integer> rules,
                                                     String... families) {
        List<Operation> operations = new java.util.ArrayList<>();
        List<Order> orders = new java.util.ArrayList<>();
        for (int i = 0; i < families.length; i++) {
            Operation operation = new Operation(10 + i, "工序 " + (i + 1), "MILL", 0, 30, 10, 0,
                    false, false, null, null, null, 0,
                    families[i], null, null, "INTERNAL", false, false, 0, null);
            operations.add(operation);
            orders.add(new Order(i + 1, "EDGE-CO-" + (char) ('A' + i),
                    "换型件 " + (char) ('A' + i), "R-EDGE", "L1",
                    NOW.plusDays(1).plusHours(i), NOW.minusDays(2 - i), NOW,
                    "medium", true, true, List.of(operation),
                    101 + i, "L01", NOW.plusDays(1).plusHours(i), null, "NORMAL", 0));
        }
        return schedule(orders, 1, false, List.of(), rules,
                List.of(new WorkWindow(NOW, NOW.plusHours(24))), true);
    }

    private static Order order(String key, LocalDateTime dueAt, LocalDateTime readyAt,
                               List<Operation> operations) {
        return new Order(1, key, "虚拟产品", "R-EDGE", "L1",
                dueAt, NOW.minusDays(1), readyAt, "medium", true, true, operations);
    }

    private static ScheduleResult schedule(List<Order> orders, int machineCount,
                                           boolean allowSplit,
                                           List<ResourceInterval> downtime,
                                           Map<String, Integer> changeoverRules,
                                           List<WorkWindow> windows) {
        return schedule(orders, machineCount, allowSplit, downtime, changeoverRules, windows,
                !changeoverRules.isEmpty());
    }

    private static ScheduleResult schedule(List<Order> orders, int machineCount,
                                           boolean allowSplit,
                                           List<ResourceInterval> downtime,
                                           Map<String, Integer> changeoverRules,
                                           List<WorkWindow> windows,
                                           boolean changeoverEnabled) {
        List<Machine> machines = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Machine("M" + index, "虚拟加工机 " + index, "MILL",
                        "虚拟规格", "medium", List.of("L1"), 0, 1, Map.of(), Map.of()))
                .toList();
        List<Person> people = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Person("P" + index, "虚拟人员 " + index,
                        Set.of("M" + index)))
                .toList();

        ScheduleInput input = new ScheduleInput(NOW, 30, 2, machines, people, orders,
                downtime, List.of(), windows, Map.of("MILL", List.of("MILL")),
                new SchedulingOptions("DUE_DATE", allowSplit, 0, true, 3),
                List.of(), List.of(), changeoverEnabled, Map.copyOf(changeoverRules));
        return Scheduler.schedule(input);
    }
}
