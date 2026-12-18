package com.machining.aps.schedule;

import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.master.MasterViews.EquipmentLineLink;
import com.machining.aps.master.MasterViews.EquipmentRow;
import com.machining.aps.master.MasterViews.PersonEquipmentLink;
import com.machining.aps.master.MasterViews.PersonRow;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.SchedulingOptions;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import com.machining.aps.schedule.SchedulePersistence.CalendarExceptionRow;
import com.machining.aps.schedule.SchedulePersistence.ChangeoverRuleRow;
import com.machining.aps.schedule.SchedulePersistence.DowntimeRow;
import com.machining.aps.schedule.SchedulePersistence.EfficiencyRow;
import com.machining.aps.schedule.SchedulePersistence.EquipmentConstraintRow;
import com.machining.aps.schedule.SchedulePersistence.LeaveRow;
import com.machining.aps.schedule.SchedulePersistence.ResourceWindowRow;
import com.machining.aps.schedule.SchedulePersistence.SchedulableOperationRow;
import com.machining.aps.schedule.SchedulePersistence.ScheduleOrderRow;
import com.machining.aps.schedule.SchedulePersistence.ShiftRow;
import com.machining.aps.schedule.SchedulePersistence.SubstitutionRow;
import com.machining.aps.settings.SettingsService;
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
    private final SettingsService settingsService;
    private final BusinessClock clock;
    private final int slotMinutes;
    private final int horizonDays;

    public ScheduleInputAssembler(
            ScheduleMapper scheduleMapper,
            MasterMapper masterMapper,
            SettingsService settingsService,
            BusinessClock clock,
            @Value("${app.scheduler.slot-minutes:30}") int slotMinutes,
            @Value("${app.scheduler.horizon-days:21}") int horizonDays
    ) {
        this.scheduleMapper = scheduleMapper;
        this.masterMapper = masterMapper;
        this.settingsService = settingsService;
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

        SchedulingOptions options = new SchedulingOptions(
                settingsService.getString("scheduler.priority_policy", "DUE_DATE"),
                settingsService.getBoolean("scheduler.allow_split", false),
                settingsService.getInt("scheduler.freeze_days", 0),
                settingsService.getBoolean("scheduler.min_change_preference", true),
                settingsService.getInt("scheduler.preparation_days", 3));
        List<WorkWindow> workWindows = new ArrayList<>(loadWorkWindows(now.toLocalDate()));
        OvertimeWindows overtime = loadOvertimeWindows(now, windowEnd);
        workWindows.addAll(overtime.globalWindows());
        boolean changeoverEnabled = settingsService.getBoolean(
                "scheduler.changeover_enabled", false);
        Map<String, Integer> changeoverMinutes = changeoverEnabled
                ? loadChangeoverMinutes() : Map.of();
        ScheduleInput input = new ScheduleInput(
                now, slotMinutes, horizonDays, machines, people, orderAssembly.orders(),
                downtime, leave, workWindows, loadAllowedGroups(), options,
                overtime.machineWindows(), overtime.personWindows(),
                changeoverEnabled, changeoverMinutes);
        return new Assembly(input, orderAssembly.operationIds());
    }

    private List<Machine> loadMachines() {
        Map<String, List<String>> linesByEquipment = new LinkedHashMap<>();
        for (EquipmentLineLink link : masterMapper.findEquipmentLines()) {
            linesByEquipment.computeIfAbsent(link.equipmentCode(), ignored -> new ArrayList<>())
                    .add(link.lineCode());
        }
        Map<String, EquipmentConstraintRow> constraints = new LinkedHashMap<>();
        for (EquipmentConstraintRow row : scheduleMapper.selectEquipmentConstraints()) {
            constraints.put(row.code(), row);
        }
        Map<String, Map<String, Double>> efficiency = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> batchCapacity = new LinkedHashMap<>();
        for (EfficiencyRow row : scheduleMapper.selectEquipmentEfficiencies()) {
            efficiency.computeIfAbsent(row.equipmentCode(), ignored -> new LinkedHashMap<>())
                    .put(row.operationGroup(), row.efficiency());
            batchCapacity.computeIfAbsent(row.equipmentCode(), ignored -> new LinkedHashMap<>())
                    .put(row.operationGroup(), row.batchCapacity());
        }

        List<Machine> machines = new ArrayList<>();
        for (EquipmentRow row : masterMapper.findActiveEquipment()) {
            List<String> lines = linesByEquipment.getOrDefault(row.code(), List.of()).stream()
                    .sorted().toList();
            EquipmentConstraintRow constraint = constraints.get(row.code());
            int precision = constraint == null ? 0 : constraint.precisionLevel();
            int parallelCapacity = constraint == null ? 1 : constraint.parallelCapacity();
            machines.add(new Machine(row.code(), row.name(), row.machineGroup(),
                    row.spec(), row.maxSize(), lines, precision, parallelCapacity,
                    efficiency.getOrDefault(row.code(), Map.of()),
                    batchCapacity.getOrDefault(row.code(), Map.of())));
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
        List<SchedulableOperationRow> operationRows = scheduleMapper.selectSchedulableOperations();
        Map<Long, Map<Long, List<SchedulableOperationRow>>> byOrderAndLot = new LinkedHashMap<>();
        for (SchedulableOperationRow row : operationRows) {
            byOrderAndLot.computeIfAbsent(row.orderId(), ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(row.lotId(), ignored -> new ArrayList<>())
                    .add(row);
        }

        List<Order> orders = new ArrayList<>();
        Map<OperationKey, Long> operationIds = new LinkedHashMap<>();
        for (ScheduleOrderRow row : scheduleMapper.selectSchedulableOrders()) {
            Map<Long, List<SchedulableOperationRow>> lots =
                    byOrderAndLot.getOrDefault(row.id(), Map.of());
            if (lots.isEmpty()) {
                orders.add(orderForLot(row, 0, "L01", List.of(), operationIds));
                continue;
            }
            for (Map.Entry<Long, List<SchedulableOperationRow>> lot : lots.entrySet()) {
                List<SchedulableOperationRow> rows = lot.getValue();
                rows.sort(Comparator.comparingInt(SchedulableOperationRow::seqNo)
                        .thenComparingLong(SchedulableOperationRow::id));
                String lotNo = rows.getFirst().lotNo();
                orders.add(orderForLot(row, lot.getKey(), lotNo, rows, operationIds));
            }
        }
        return new OrderAssembly(orders, operationIds);
    }

    private Order orderForLot(
            ScheduleOrderRow row,
            long lotId,
            String lotNo,
            List<SchedulableOperationRow> operationRows,
            Map<OperationKey, Long> operationIds
    ) {
        List<Operation> operations = new ArrayList<>();
        for (int index = 0; index < operationRows.size(); index++) {
            SchedulableOperationRow op = operationRows.get(index);
            boolean started = "IN_PROGRESS".equals(op.status()) || op.actualStartAt() != null;
            // 计划员确认的返工追加数量（lot_operation.rework_qty）计入该工序的总需求
            int effectivePlannedQty = op.plannedQty() + op.reworkQty();
            operations.add(new Operation(
                    op.seqNo(), op.operationName(), op.operationGroup(),
                    op.setupMinutes(), op.unitMinutes(), effectivePlannedQty, op.completedQty(),
                    started, op.locked(), op.actualEquipmentCode(), op.actualPersonCode(),
                    op.designatedEquipmentCode(), op.minPrecisionLevel(), op.preparationFamily(),
                    op.toolGroup(), op.fixtureGroup(), op.executionMode(),
                    op.firstArticleRequired(), op.inspectionRequired(), op.waitMinutes(),
                    op.outsourcingLeadDays()));
            operationIds.put(new OperationKey(row.id(), lotId, index), op.id());
        }
        return new Order(row.id(), row.productionNo(), row.productName(),
                row.routeCode(), row.lineCode(), row.dueAt(), row.orderDate(), row.readyAt(),
                row.sizeCode(), row.materialReady(), row.programReady(), List.copyOf(operations),
                lotId, lotNo, row.internalDueAt(), row.customerLevel(), row.orderType(),
                row.urgentLevel());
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

    private OvertimeWindows loadOvertimeWindows(LocalDateTime from, LocalDateTime to) {
        List<WorkWindow> global = new ArrayList<>();
        List<ResourceInterval> machines = new ArrayList<>();
        List<ResourceInterval> people = new ArrayList<>();
        Map<String, List<String>> peopleByGroup = new LinkedHashMap<>();
        for (PersonRow person : masterMapper.findActivePeople()) {
            if (person.groupCode() != null) {
                peopleByGroup.computeIfAbsent(person.groupCode(), ignored -> new ArrayList<>())
                        .add(person.code());
            }
        }
        for (ResourceWindowRow row : scheduleMapper.selectActiveResourceWindows(from, to)) {
            switch (row.resourceType()) {
                case "ALL" -> global.add(new WorkWindow(row.startAt(), row.endAt()));
                case "EQUIPMENT" -> {
                    if (row.resourceCode() != null) {
                        machines.add(resourceInterval(row.resourceCode(), row));
                    }
                }
                case "PERSON" -> {
                    if (row.resourceCode() != null) {
                        people.add(resourceInterval(row.resourceCode(), row));
                    }
                }
                case "GROUP" -> {
                    if (row.resourceCode() != null) {
                        for (String personCode : peopleByGroup.getOrDefault(
                                row.resourceCode(), List.of())) {
                            people.add(resourceInterval(personCode, row));
                        }
                    }
                }
                default -> {
                    // Unknown resource types never create implicit capacity.
                }
            }
        }
        return new OvertimeWindows(global, machines, people);
    }

    private ResourceInterval resourceInterval(String resourceCode, ResourceWindowRow row) {
        return new ResourceInterval(resourceCode, row.startAt(), row.endAt(), row.note());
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

    private Map<String, Integer> loadChangeoverMinutes() {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (ChangeoverRuleRow rule : scheduleMapper.selectActiveChangeoverRules()) {
            result.put(rule.fromFamily() + "|" + rule.toFamily(), rule.changeoverMinutes());
        }
        return result;
    }

    public record OperationKey(long orderId, long lotId, int opIndex) {
    }

    public record Assembly(ScheduleInput input, Map<OperationKey, Long> operationIds) {
    }

    private record OrderAssembly(List<Order> orders, Map<OperationKey, Long> operationIds) {
    }

    private record OvertimeWindows(
            List<WorkWindow> globalWindows,
            List<ResourceInterval> machineWindows,
            List<ResourceInterval> personWindows
    ) {
    }
}
