package com.yimu.aps.schedule;

import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.master.MasterService;
import com.yimu.aps.master.RouteTemplate;
import com.yimu.aps.master.MasterViews.EquipmentResource;
import com.yimu.aps.master.MasterViews.PersonResource;
import com.yimu.aps.master.MasterViews.ResourceDirectory;
import com.yimu.aps.order.OrderMapper;
import com.yimu.aps.order.OrderPersistence.OrderOperation;
import com.yimu.aps.order.OrderPersistence.SalesOrder;
import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.Person;
import com.yimu.aps.schedule.ScheduleModels.ResourceInterval;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.WorkWindow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Rebuilds the pure scheduler input from MySQL master data, orders and calendars. */
@Component
public class ScheduleInputFactory {
    private final MasterService masterService;
    private final OrderMapper orderMapper;
    private final ScheduleReadMapper readMapper;
    private final BusinessClock clock;
    private final int slotMinutes;
    private final int horizonDays;

    public ScheduleInputFactory(
            MasterService masterService,
            OrderMapper orderMapper,
            ScheduleReadMapper readMapper,
            BusinessClock clock,
            @Value("${app.scheduler.slot-minutes:30}") int slotMinutes,
            @Value("${app.scheduler.horizon-days:21}") int horizonDays
    ) {
        this.masterService = masterService;
        this.orderMapper = orderMapper;
        this.readMapper = readMapper;
        this.clock = clock;
        this.slotMinutes = slotMinutes;
        this.horizonDays = horizonDays;
    }

    public record OperationKey(long orderId, int operationIndex) {
    }

    public record BuiltInput(ScheduleInput input, Map<OperationKey, Long> operationIds) {
    }

    public BuiltInput build() {
        LocalDateTime now = clock.now();
        Map<OperationKey, Long> operationIds = new LinkedHashMap<>();
        ResourceDirectory resources = masterService.resources();

        List<Machine> machines = new ArrayList<>();
        for (EquipmentResource equipment : resources.equipment()) {
            machines.add(new Machine(
                    equipment.code(), equipment.name(), equipment.machineGroup(),
                    equipment.spec(), equipment.maxSize(), equipment.lineCodes()
            ));
        }

        List<Person> people = new ArrayList<>();
        for (PersonResource person : resources.people()) {
            people.add(new Person(
                    person.code(), person.name(), Set.copyOf(person.equipmentCodes())
            ));
        }

        List<Order> orders = new ArrayList<>();
        for (SalesOrder header : orderMapper.selectAllForScheduling()) {
            if (inactive(header.status())) {
                continue;
            }
            List<Operation> operations = new ArrayList<>();
            for (OrderOperation operation : orderMapper.selectOperations(header.id())) {
                boolean started = operation.actualStartAt() != null
                        || "IN_PROGRESS".equalsIgnoreCase(operation.status())
                        || "RUNNING".equalsIgnoreCase(operation.status());
                operationIds.put(
                        new OperationKey(header.id(), operations.size()), operation.id()
                );
                operations.add(new Operation(
                        operation.seqNo(),
                        operation.operationName(),
                        operation.operationGroup(),
                        operation.setupMinutes(),
                        operation.unitMinutes(),
                        operation.plannedQty(),
                        operation.completedQty(),
                        started,
                        operation.locked(),
                        null,
                        null
                ));
            }
            orders.add(new Order(
                    header.id(),
                    header.productionNo(),
                    header.productName(),
                    header.routeCode(),
                    header.lineCode(),
                    header.dueAt(),
                    header.orderDate(),
                    header.readyAt(),
                    header.sizeCode(),
                    header.materialReady(),
                    header.programReady(),
                    operations
            ));
        }

        List<WorkWindow> windows = buildWorkWindows(now.toLocalDate());
        List<ResourceInterval> downtime = readMapper.findFutureDowntime(now).stream()
                .map(row -> new ResourceInterval(
                        row.resourceCode(), row.startAt(), row.endAt(), row.reason()))
                .toList();
        List<ResourceInterval> leave = readMapper.findFutureLeave(now).stream()
                .map(row -> new ResourceInterval(
                        row.resourceCode(), row.startAt(), row.endAt(), row.reason()))
                .toList();

        ScheduleInput input = new ScheduleInput(
                now, slotMinutes, horizonDays, machines, people, orders,
                downtime, leave, windows, buildAllowedGroups()
        );
        return new BuiltInput(input, operationIds);
    }

    public RouteTemplate findRoute(String routeCode) {
        if (routeCode == null || routeCode.isBlank()) {
            return null;
        }
        return masterService.routes(null).stream()
                .filter(route -> route.code().equals(routeCode.trim()))
                .findFirst()
                .orElse(null);
    }

    private List<WorkWindow> buildWorkWindows(LocalDate today) {
        List<ScheduleReadMapper.ShiftRow> shifts = readMapper.findActiveShifts();
        List<WorkWindow> windows = new ArrayList<>();
        LocalDate firstDay = today.minusDays(1);
        for (int offset = 0; offset <= horizonDays + 1; offset++) {
            LocalDate date = firstDay.plusDays(offset);
            int weekday = date.getDayOfWeek().getValue();
            for (ScheduleReadMapper.ShiftRow shift : shifts) {
                if (shift.weekday() != weekday || shift.endMinute() <= shift.startMinute()) {
                    continue;
                }
                LocalDateTime start = date.atStartOfDay().plusMinutes(shift.startMinute());
                LocalDateTime end = date.atStartOfDay().plusMinutes(shift.endMinute());
                windows.add(new WorkWindow(start, end));
            }
        }
        return windows;
    }

    private Map<String, List<String>> buildAllowedGroups() {
        Map<String, LinkedHashSet<String>> groups = new LinkedHashMap<>();
        for (ScheduleReadMapper.SubstitutionRow rule : readMapper.findActiveSubstitutions()) {
            groups.computeIfAbsent(rule.fromGroup(), ignored -> new LinkedHashSet<>())
                    .add(rule.fromGroup());
            groups.get(rule.fromGroup()).add(rule.toGroup());
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        groups.forEach((group, allowed) -> result.put(group, List.copyOf(allowed)));
        return result;
    }

    private static boolean inactive(String status) {
        if (status == null) {
            return false;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        return normalized.contains("CANCEL")
                || normalized.contains("COMPLETED")
                || normalized.contains("CLOSED")
                || status.contains("取消")
                || status.contains("完成");
    }
}
