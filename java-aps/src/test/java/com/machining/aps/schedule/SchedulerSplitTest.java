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

class SchedulerSplitTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);

    @Test
    void splitsOnlyLateOperationAcrossMachinesAndNextOperationWaitsForAllParts() {
        ScheduleResult result = schedule(2, true, null);

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(2);
        assertThat(firstOperation).extracting(ScheduledTask::splitNo).containsExactly(0, 1);
        assertThat(firstOperation).extracting(ScheduledTask::allocatedQty)
                .containsExactlyInAnyOrder(5, 5);
        assertThat(firstOperation).extracting(ScheduledTask::machineCode)
                .doesNotHaveDuplicates();
        assertThat(firstOperation).allSatisfy(task -> {
            assertThat(task.qty()).isEqualTo(10);
            assertThat(task.durationMinutes()).isEqualTo(360);
            assertThat(task.standardDurationMinutes()).isEqualTo(360);
            assertThat(task.startAt()).isEqualTo(NOW);
            assertThat(task.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 14, 0));
        });

        ScheduledTask second = tasks(result, 1).getFirst();
        LocalDateTime allPartsComplete = firstOperation.stream()
                .map(ScheduledTask::endAt).max(LocalDateTime::compareTo).orElseThrow();
        assertThat(second.startAt()).isEqualTo(allPartsComplete);
        assertThat(second.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 14, 16, 0));
        assertThat(result.metrics().late()).isZero();
    }

    @Test
    void disabledSplitKeepsSingleTaskEvenWhenInternalDueCannotBeMet() {
        ScheduleResult result = schedule(2, false, null);

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(1);
        assertThat(firstOperation.getFirst().splitNo()).isZero();
        assertThat(firstOperation.getFirst().allocatedQty()).isEqualTo(10);
        assertThat(firstOperation.getFirst().machineCode()).isEqualTo("M1");
        assertThat(result.metrics().late()).isEqualTo(1);
    }

    @Test
    void designatedEquipmentRemainsAHardConstraintAndIsNotSplitElsewhere() {
        ScheduleResult result = schedule(2, true, "M1");

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(1);
        assertThat(firstOperation.getFirst().machineCode()).isEqualTo("M1");
        assertThat(firstOperation.getFirst().allocatedQty()).isEqualTo(10);
    }

    @Test
    void designatedEquipmentThatCannotTakeTheTaskLeavesItUnassignedInsteadOfFallingBack() {
        // 资源池中只有 M1/M2，硬指定不存在（或停机/不兼容）的 M3：不允许回退到其他机台。
        ScheduleResult result = schedule(2, true, "M3");

        List<ScheduledTask> firstOperation = tasks(result, 0);
        assertThat(firstOperation).hasSize(1);
        ScheduledTask only = firstOperation.getFirst();
        assertThat(only.unassigned()).isTrue();
        assertThat(only.machineCode()).isNull();
        assertThat(only.personCode()).isNull();
        assertThat(only.allocatedQty()).isEqualTo(10);
    }

    private static List<ScheduledTask> tasks(ScheduleResult result, int opIndex) {
        return result.tasks().stream().filter(task -> task.opIndex() == opIndex).toList();
    }

    private static ScheduleResult schedule(int machineCount, boolean allowSplit,
                                           String designatedEquipment) {
        List<Machine> machines = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Machine("M" + index, "虚拟加工机 " + index, "MILL",
                        "虚拟规格", "medium", List.of("L1"), 0, 1, Map.of(), Map.of()))
                .toList();
        List<Person> people = java.util.stream.IntStream.rangeClosed(1, machineCount)
                .mapToObj(index -> new Person("P" + index, "虚拟人员 " + index,
                        Set.of("M" + index)))
                .toList();

        Operation first = new Operation(10, "首工序", "MILL", 60, 60, 10, 0,
                false, false, null, null, designatedEquipment, 0,
                null, null, null, "INTERNAL", false, false, 0, null);
        Operation second = new Operation(20, "后工序", "MILL", 0, 10, 10, 0,
                false, false, null, null);
        LocalDateTime due = LocalDateTime.of(2026, 12, 14, 16, 0);
        Order order = new Order(1, "V-SPLIT-001", "虚拟拆分件", "R-SPLIT", "L1",
                due, NOW.minusDays(1), NOW, "medium", true, true,
                List.of(first, second), 101, "L01", due,
                null, "NORMAL", 0);

        ScheduleInput input = new ScheduleInput(NOW, 30, 2, machines, people, List.of(order),
                List.of(), List.of(), List.of(new WorkWindow(NOW, NOW.plusHours(12))),
                Map.of("MILL", List.of("MILL")),
                new SchedulingOptions("DUE_DATE", allowSplit, 0, true, 3));
        return Scheduler.schedule(input);
    }
}
