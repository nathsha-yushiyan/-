package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.SchedulingOptions;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OvertimeCalendarTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2035, 1, 2, 8, 0);
    private static final WorkWindow DAY_SHIFT = new WorkWindow(NOW, NOW.plusHours(4));
    private static final ResourceInterval MACHINE_OVERTIME = new ResourceInterval(
            "M1", NOW.plusHours(4), NOW.plusHours(6), "虚拟设备加班");
    private static final ResourceInterval PERSON_OVERTIME = new ResourceInterval(
            "P1", NOW.plusHours(4), NOW.plusHours(6), "虚拟人员加班");

    @Test
    void overtimeOnlyAddsCapacityWhenBothRequiredResourcesAreAvailable() {
        ScheduleResult withoutOvertime = schedule(List.of(), List.of());
        assertThat(withoutOvertime.tasks().getFirst().unassigned()).isTrue();

        ScheduleResult machineOnly = schedule(List.of(MACHINE_OVERTIME), List.of());
        assertThat(machineOnly.tasks().getFirst().unassigned()).isTrue();

        ScheduleResult bothResources = schedule(
                List.of(MACHINE_OVERTIME), List.of(PERSON_OVERTIME));
        assertThat(bothResources.tasks().getFirst().unassigned()).isFalse();
        assertThat(bothResources.tasks().getFirst().startAt()).isEqualTo(NOW);
        assertThat(bothResources.tasks().getFirst().endAt()).isEqualTo(NOW.plusHours(6));
    }

    private ScheduleResult schedule(List<ResourceInterval> machineOvertime,
                                    List<ResourceInterval> personOvertime) {
        Machine machine = new Machine("M1", "虚拟加工中心", "MILL", null, "small",
                List.of("L1"));
        Person person = new Person("P1", "虚拟操作工", Set.of("M1"));
        Operation operation = new Operation(1, "虚拟工序", "MILL", 360, 0,
                1, 0, false, false, null, null);
        Order order = new Order(1, "IT-OT-1", "虚拟产品", "R1", "L1",
                NOW.plusDays(1), NOW.minusDays(1), NOW, "small", true, true,
                List.of(operation));
        ScheduleInput input = new ScheduleInput(NOW, 30, 2, List.of(machine), List.of(person),
                List.of(order), List.of(), List.of(), List.of(DAY_SHIFT),
                Map.of("MILL", List.of("MILL")), SchedulingOptions.defaults(),
                machineOvertime, personOvertime);
        return Scheduler.schedule(input);
    }
}
