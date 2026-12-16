package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.Person;
import com.yimu.aps.schedule.ScheduleModels.ResourceInterval;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;
import com.yimu.aps.schedule.ScheduleModels.WorkWindow;
import com.yimu.aps.schedule.ScheduleValidator.Issue;
import com.yimu.aps.schedule.ScheduleValidator.Report;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleValidatorTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);
    private static final LocalDateTime DUE = NOW.plusDays(10);
    private static final String MACHINE = "M01";
    private static final String PERSON = "P01";
    private static final String UNQUALIFIED_PERSON = "P02";

    @Test
    void acceptsSequenceAndResourceCompatiblePlan() {
        ScheduleInput input = input(operations(2), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON),
                task(1, NOW.plusHours(2), NOW.plusHours(4), MACHINE, PERSON)
        ));

        assertThat(report.errorCount()).isZero();
        assertThat(report.taskCount()).isEqualTo(2);
        assertThat(report.assignedCount()).isEqualTo(2);
    }

    @Test
    void reportsMissingOperationSequenceAndMachinePersonOverlaps() {
        ScheduleInput input = input(operations(3), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON),
                task(1, NOW.plusHours(1), NOW.plusHours(3), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains(
                "MISSING_OPERATION", "OPERATION_ORDER",
                "EQUIPMENT_OVERLAP", "PERSON_OVERLAP");
        assertThat(report.errorCount()).isGreaterThanOrEqualTo(4);
    }

    @Test
    void reportsPersonWithoutEquipmentQualification() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, UNQUALIFIED_PERSON)
        ));

        assertThat(codes(report)).contains("PERSON_NOT_QUALIFIED");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    @Test
    void reportsMachineDowntimeAndPersonLeave() {
        List<ResourceInterval> downtime = List.of(new ResourceInterval(
                MACHINE, NOW.plusMinutes(30), NOW.plusMinutes(90), "故障测试"));
        List<ResourceInterval> leave = List.of(new ResourceInterval(
                PERSON, NOW.plusMinutes(90), NOW.plusMinutes(150), "请假测试"));
        ScheduleInput input = input(operations(1), downtime, leave, workingDays());

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("MACHINE_DOWNTIME", "PERSON_LEAVE");
    }

    @Test
    void reportsTaskOutsideWorkWindow() {
        ScheduleInput input = input(operations(1), List.of(), List.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(1))));

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("OUTSIDE_WORK_WINDOW");
    }

    @Test
    void reportsUnassignedOperationAsWarningInsteadOfSilentlyDroppingIt() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        ScheduledTask unassigned = new ScheduledTask(
                100, "O-1", 0, "工序1", "mill", null, null, null, null,
                120, 100, 10, 0, 10, false, false, true, false);

        Report report = ScheduleValidator.validate(input, List.of(unassigned));

        assertThat(report.errorCount()).isZero();
        assertThat(report.warningCount()).isEqualTo(1);
        assertThat(codes(report)).contains("UNASSIGNED");
        assertThat(report.assignedCount()).isZero();
    }

    @Test
    void reportsPartiallyAssignedTaskAsHardErrorEvenWhenUnassignedFlagIsSet() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        ScheduledTask partial = new ScheduledTask(
                100, "O-1", 0, "工序1", "mill", MACHINE, null, NOW, NOW.plusHours(2),
                120, 100, 10, 0, 10, true, false, true, false);

        Report report = ScheduleValidator.validate(input, List.of(partial));

        assertThat(codes(report)).contains("INCOMPLETE_ASSIGNMENT");
        assertThat(codes(report)).doesNotContain("UNASSIGNED");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    @Test
    void reportsInvalidTaskTimeRange() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW.plusHours(2), NOW, MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("INVALID_TIME_RANGE");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    private static Set<String> codes(Report report) {
        return report.issues().stream().map(Issue::code).collect(java.util.stream.Collectors.toSet());
    }

    private static List<Operation> operations(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(index -> new Operation(
                        (index + 1) * 10, "工序" + (index + 1), "mill",
                        0, 10, 10, 0, false, false, null, null))
                .toList();
    }

    private static List<WorkWindow> workingDays() {
        return List.of(new WorkWindow(NOW, NOW.plusDays(2)));
    }

    private static ScheduleInput input(
            List<Operation> operations,
            List<ResourceInterval> downtime,
            List<ResourceInterval> leave,
            List<WorkWindow> windows
    ) {
        Machine machine = new Machine(MACHINE, "测试设备", "mill", "", "medium", List.of("L1"));
        Person qualified = new Person(PERSON, "合格人员", Set.of(MACHINE));
        Person unqualified = new Person(UNQUALIFIED_PERSON, "无资格人员", Set.of());
        Order order = new Order(
                100, "O-1", "测试零件", "R-1", "L1", DUE,
                NOW.minusDays(1), NOW, "small", true, true, operations);
        return new ScheduleInput(
                NOW, 30, 21, List.of(machine), List.of(qualified, unqualified),
                List.of(order), downtime, leave, windows, Map.of("mill", List.of("mill")));
    }

    private static ScheduledTask task(
            int opIndex,
            LocalDateTime start,
            LocalDateTime end,
            String machineCode,
            String personCode
    ) {
        return new ScheduledTask(
                100, "O-1", opIndex, "工序" + (opIndex + 1), "mill",
                machineCode, personCode, start, end, 120, 100, 10,
                0, 10, true, false, false, false);
    }
}
