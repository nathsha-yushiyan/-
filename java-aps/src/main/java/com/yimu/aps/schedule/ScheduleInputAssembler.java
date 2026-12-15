package com.yimu.aps.schedule;

import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.master.MasterMapper;
import com.yimu.aps.master.MasterViews.EquipmentLineLink;
import com.yimu.aps.master.MasterViews.EquipmentRow;
import com.yimu.aps.master.MasterViews.PersonEquipmentLink;
import com.yimu.aps.master.MasterViews.PersonRow;
import com.yimu.aps.order.OrderPersistence.OrderOperation;
import com.yimu.aps.order.OrderPersistence.SalesOrder;
import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.Person;
import com.yimu.aps.schedule.ScheduleModels.ResourceInterval;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.WorkWindow;
import com.yimu.aps.schedule.SchedulePersistence.CalendarExceptionRow;
import com.yimu.aps.schedule.SchedulePersistence.DowntimeRow;
import com.yimu.aps.schedule.SchedulePersistence.LeaveRow;
import com.yimu.aps.schedule.SchedulePersistence.ShiftRow;
import com.yimu.aps.schedule.SchedulePersistence.SubstitutionRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Builds the pure scheduler contract from order snapshots, resources and calendars. */
@Component
public class ScheduleInputAssembler {
    private final ScheduleMapper scheduleMapper;
    private final MasterMapper masterMapper;
    private final BusinessClock clock;
    private final int slotMinutes;
    private final int horizonDays;

    public ScheduleInputAssembler(
            ScheduleMapper scheduleMapper,
            MasterMapper masterMapper,
            BusinessClock clock,
            @Value("${app.scheduler.slot-minutes:30}") int slotMinutes,
            @Value("${app.scheduler.horizon-days:21}") int horizonDays
    ) {
        this.scheduleMapper = scheduleMapper;
        this.masterMapper = masterMapper;
        this.clock = clock;
        this.slotMinutes = slotMinutes;
        this.horizonDays = horizonDays;
    }

    public Assembly assemble() {
        return assembleAt(clock.now());
    }

    public Assembly assembleAt(LocalDateTime now) {
        LocalDateTime windowEnd = now.plusDays(horizonDays);
        List<Machine> machines = loadMachines();
        List<Person> people = loadPeople();
        OrderAssembly orderAssembly = loadOrders();

        List<ResourceInterval> downtime = new ArrayList<>();
        for (DowntimeRow row : scheduleMapper.selectActiveDowntime(now, windowEnd)) {
            downtime.add(new ResourceInterval(row.equipmentCode(), row.startAt(), row.endAt(), row.reason()));
        }
        List<ResourceInterval> leave = new ArrayList<>();
        for (LeaveRow row : scheduleMapper.selectActiveLeave(now, windowEnd)) {
            leave.add(new ResourceInterval(row.personCode(), row.startAt(), row.endAt(), row.reason()));
        }

        ScheduleInput input = new ScheduleInput(
                now, slotMinutes, horizonDays, machines, people, orderAssembly.orders(),
                downtime, leave, loadWorkWindows(now.toLocalDate()), loadAllowedGroups());
        return new Assembly(input, orderAssembly.operationIds());
    }

    private List<Machine> loadMachines() {
        Map<String, List<String>> linesByEquipment = new LinkedHashMap<>();
        for (EquipmentLineLink link : masterMapper.findEquipmentLines()) {
            linesByEquipment.computeIfAbsent(link.equipmentCode(), ignored -> new ArrayList<>())
                    .add(link.lineCode());
        }
        List<Machine> machines = new ArrayList<>();
        for (EquipmentRow row : masterMapper.findActiveEquipment()) {
            List<String> lines = linesByEquipment.getOrDefault(row.code(), List.of()).stream()
                    .sorted().toList();
            machines.add(new Machine(row.code(), row.name(), row.machineGroup(),
                    row.spec(), row.maxSize(), lines));
        }
        return machines;
    }

    private List<Person> loadPeople() {
        Map<String, Set<String>> equipmentByPerson = new LinkedHashMap<>();
        for (PersonEquipmentLink link : masterMapper.findPersonEquipmentLinks()) {
            equipmentByPerson.computeIfAbsent(link.personCode(), ignored -> new LinkedHashSet<>())
                    .add(link.equipmentCode());
        }
        List<Person> people = new ArrayList<>();
        for (PersonRow row : masterMapper.findActivePeople()) {
            people.add(new Person(row.code(), row.name(),
                    Set.copyOf(equipmentByPerson.getOrDefault(row.code(), Set.of()))));
        }
        return people;
    }

    private OrderAssembly loadOrders() {
        Map<Long, List<OrderOperation>> operationsByOrder = scheduleMapper.selectSchedulableOperations()
                .stream()
                .collect(Collectors.groupingBy(OrderOperation::orderId, LinkedHashMap::new, Collectors.toList()));
        List<Order> orders = new ArrayList<>();
        Map<OperationKey, Long> operationIds = new LinkedHashMap<>();
        for (SalesOrder row : scheduleMapper.selectSchedulableOrders()) {
            List<OrderOperation> operationRows = operationsByOrder.getOrDefault(row.id(), List.of());
            operationRows.sort(Comparator.comparingInt(OrderOperation::seqNo)
                    .thenComparingLong(OrderOperation::id));
            List<Operation> operations = new ArrayList<>();
            for (int index = 0; index < operationRows.size(); index++) {
                OrderOperation op = operationRows.get(index);
                boolean started = "IN_PROGRESS".equals(op.status()) || op.actualStartAt() != null;
                operations.add(new Operation(
                        op.seqNo(), op.operationName(), op.operationGroup(),
                        op.setupMinutes(), op.unitMinutes(), op.plannedQty(), op.completedQty(),
                        started, op.locked(), op.actualEquipmentCode(), op.actualPersonCode()));
                operationIds.put(new OperationKey(row.id(), index), op.id());
            }
            orders.add(new Order(row.id(), row.productionNo(), row.productName(),
                    row.routeCode(), row.lineCode(), row.dueAt(), row.orderDate(), row.readyAt(),
                    row.sizeCode(), row.materialReady(), row.programReady(), List.copyOf(operations)));
        }
        return new OrderAssembly(orders, operationIds);
    }

    private List<WorkWindow> loadWorkWindows(LocalDate today) {
        LocalDate from = today.minusDays(1);
        LocalDate to = today.plusDays(horizonDays);
        Map<Integer, List<ShiftRow>> shiftsByWeekday = scheduleMapper.selectActiveShifts().stream()
                .collect(Collectors.groupingBy(ShiftRow::weekday));
        Map<LocalDate, CalendarExceptionRow> exceptions = new LinkedHashMap<>();
        for (CalendarExceptionRow exception : scheduleMapper.selectCalendarExceptions(from, to)) {
            exceptions.put(exception.exceptionDate(), exception);
        }

        List<WorkWindow> windows = new ArrayList<>();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            CalendarExceptionRow exception = exceptions.get(date);
            if (exception != null && !exception.working()) {
                continue;
            }
            if (exception != null && exception.working()
                    && exception.startMinute() != null && exception.endMinute() != null) {
                windows.add(window(date, exception.startMinute(), exception.endMinute()));
                continue;
            }
            for (ShiftRow shift : shiftsByWeekday.getOrDefault(date.getDayOfWeek().getValue(), List.of())) {
                windows.add(window(date, shift.startMinute(), shift.endMinute()));
            }
        }
        return windows;
    }

    private WorkWindow window(LocalDate date, int startMinute, int endMinute) {
        return new WorkWindow(date.atStartOfDay().plusMinutes(startMinute),
                date.atStartOfDay().plusMinutes(endMinute));
    }

    private Map<String, List<String>> loadAllowedGroups() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (SubstitutionRow rule : scheduleMapper.selectActiveSubstitutions()) {
            List<String> groups = result.computeIfAbsent(rule.fromGroup(), ignored -> new ArrayList<>());
            if (!groups.contains(rule.toGroup())) {
                groups.add(rule.toGroup());
            }
        }
        // The preferred same-group resource must remain eligible even if rules are incomplete.
        result.forEach((from, targets) -> {
            if (!targets.contains(from)) {
                targets.addFirst(from);
            }
        });
        return result;
    }

    public record OperationKey(long orderId, int opIndex) {
    }

    public record Assembly(ScheduleInput input, Map<OperationKey, Long> operationIds) {
    }

    private record OrderAssembly(List<Order> orders, Map<OperationKey, Long> operationIds) {
    }
}
