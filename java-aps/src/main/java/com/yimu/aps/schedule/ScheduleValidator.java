package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.Person;
import com.yimu.aps.schedule.ScheduleModels.ResourceInterval;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent hard-constraint and completeness checks for a generated plan.
 *
 * <p>The scheduler avoids these conflicts while building a plan. This class deliberately
 * inspects the resulting tasks again so regressions, bad persisted snapshots and manual
 * data changes are reported in Chinese instead of being silently treated as valid.</p>
 */
public final class ScheduleValidator {
    public static final String ERROR = "ERROR";
    public static final String WARNING = "WARNING";

    private static final List<String> SIZE_ORDER = List.of("small", "medium", "long");

    private ScheduleValidator() {
    }

    public record Issue(
            String severity,
            String category,
            String code,
            long orderId,
            String orderKey,
            int opIndex,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String message
    ) {
    }

    public record Report(
            int errorCount,
            int warningCount,
            int taskCount,
            int assignedCount,
            List<Issue> issues
    ) {
    }

    private record TaskKey(long orderId, int opIndex) {
    }

    public static Report validate(ScheduleInput input, List<ScheduledTask> tasks) {
        List<Issue> issues = new ArrayList<>();
        Map<String, Machine> machines = new LinkedHashMap<>();
        Map<String, Person> people = new LinkedHashMap<>();
        Map<Long, Order> orders = new LinkedHashMap<>();
        Map<TaskKey, Operation> operations = new LinkedHashMap<>();
        Map<TaskKey, ScheduledTask> taskByKey = new LinkedHashMap<>();

        for (Machine machine : input.machines()) {
            machines.put(machine.code(), machine);
        }
        for (Person person : input.people()) {
            people.put(person.code(), person);
        }
        for (Order order : input.orders()) {
            orders.put(order.id(), order);
            for (int index = 0; index < order.operations().size(); index++) {
                operations.put(new TaskKey(order.id(), index), order.operations().get(index));
            }
        }
        for (ScheduledTask task : tasks) {
            TaskKey key = new TaskKey(task.orderId(), task.opIndex());
            ScheduledTask duplicate = taskByKey.putIfAbsent(key, task);
            if (duplicate != null) {
                add(issues, ERROR, "工序", "DUPLICATE_TASK", task, null,
                        "同一工序在排产结果中出现多条任务记录");
            }
        }

        for (Order order : input.orders()) {
            validateOrder(order, taskByKey, issues);
        }

        SlotCalendar calendar = SlotCalendar.build(input.workWindows(), input.slotMinutes());
        int assignedCount = 0;
        for (ScheduledTask task : tasks) {
            if (isAssigned(task)) {
                assignedCount++;
            }
            validateTask(task, input, orders, operations, machines, people, calendar, issues);
        }

        validateOverlaps(tasks, true, issues);
        validateOverlaps(tasks, false, issues);

        issues.sort(Comparator
                .comparingInt((Issue issue) -> ERROR.equals(issue.severity()) ? 0 : 1)
                .thenComparingLong(Issue::orderId)
                .thenComparingInt(Issue::opIndex)
                .thenComparing(Issue::code));
        int errors = (int) issues.stream().filter(issue -> ERROR.equals(issue.severity())).count();
        int warnings = issues.size() - errors;
        return new Report(errors, warnings, tasks.size(), assignedCount, List.copyOf(issues));
    }

    private static void validateOrder(
            Order order,
            Map<TaskKey, ScheduledTask> taskByKey,
            List<Issue> issues
    ) {
        ScheduledTask previous = null;
        boolean previousUnassigned = false;
        boolean hasActiveOperation = false;
        boolean completePlan = true;
        LocalDateTime latestEnd = null;

        for (int index = 0; index < order.operations().size(); index++) {
            Operation operation = order.operations().get(index);
            if (operation.complete()) {
                previous = null;
                previousUnassigned = false;
                continue;
            }
            hasActiveOperation = true;
            TaskKey key = new TaskKey(order.id(), index);
            ScheduledTask task = taskByKey.get(key);
            if (task == null) {
                completePlan = false;
                previous = null;
                previousUnassigned = true;
                add(issues, ERROR, "工序", "MISSING_OPERATION", order, index, null,
                        "工序遗漏：订单存在未完成工序，但排产结果没有对应任务");
                continue;
            }
            if (!isAssigned(task)) {
                completePlan = false;
                previous = null;
                previousUnassigned = true;
                continue;
            }
            if (previousUnassigned) {
                add(issues, ERROR, "工序", "PREDECESSOR_NOT_SCHEDULED", task, null,
                        "前道工序缺失或未排出，后道工序却已有开始时间");
            }
            if (previous != null && previous.endAt() != null
                    && task.startAt().isBefore(previous.endAt())) {
                add(issues, ERROR, "工序", "OPERATION_ORDER", task, null,
                        "工序顺序冲突：本道工序开始于前道工序结束之前（前道为 "
                                + previous.orderKey() + " 第 " + (previous.opIndex() + 1) + " 道）");
            }
            if (task.endAt() != null && (latestEnd == null || task.endAt().isAfter(latestEnd))) {
                latestEnd = task.endAt();
            }
            previous = task;
            previousUnassigned = false;
        }

        if (hasActiveOperation && completePlan && latestEnd != null && latestEnd.isAfter(order.dueAt())) {
            long lateMinutes = Math.max(0, Duration.between(order.dueAt(), latestEnd).toMinutes());
            add(issues, WARNING, "交期", "ORDER_LATE", order, -1, null,
                    "订单预计晚于要求交期约 " + lateMinutes + " 分钟");
        }
    }

    private static void validateTask(
            ScheduledTask task,
            ScheduleInput input,
            Map<Long, Order> orders,
            Map<TaskKey, Operation> operations,
            Map<String, Machine> machines,
            Map<String, Person> people,
            SlotCalendar calendar,
            List<Issue> issues
    ) {
        Order order = orders.get(task.orderId());
        Operation operation = operations.get(new TaskKey(task.orderId(), task.opIndex()));
        if (operation == null) {
            add(issues, ERROR, "工序", "UNKNOWN_OPERATION", task, null,
                    "排产任务对应的工序不存在于当前订单快照");
            return;
        }
        if (task.startAt() == null || task.endAt() == null
                || task.machineCode() == null || task.personCode() == null) {
            boolean completelyUnassigned = task.unassigned()
                    && task.startAt() == null && task.endAt() == null
                    && task.machineCode() == null && task.personCode() == null;
            if (completelyUnassigned) {
                add(issues, WARNING, "工序", "UNASSIGNED", task, null,
                        "工序未排出：当前班次、设备/人员资格或时间窗口内没有可用空档");
            } else {
                add(issues, ERROR, "时间", "INCOMPLETE_ASSIGNMENT", task, null,
                        "任务只包含部分排产字段，缺少设备、人员、开始时间或结束时间");
            }
            return;
        }
        if (!task.endAt().isAfter(task.startAt())) {
            add(issues, ERROR, "时间", "INVALID_TIME_RANGE", task, null,
                    "任务结束时间必须晚于开始时间");
            return;
        }

        Machine machine = machines.get(task.machineCode());
        Person person = people.get(task.personCode());
        if (machine == null) {
            add(issues, ERROR, "设备", "UNKNOWN_MACHINE", task, task.machineCode(),
                    "任务使用了设备清单中不存在的设备");
        } else {
            List<String> allowedGroups = input.allowedGroups()
                    .getOrDefault(operation.group(), List.of(operation.group()));
            if (!allowedGroups.contains(machine.group())) {
                add(issues, ERROR, "设备", "GROUP_NOT_ALLOWED", task, machine.code(),
                        "设备组 " + machine.group() + " 不在工序 " + operation.group() + " 的允许替代范围内");
            }
            if (!"qc".equals(machine.group()) && order != null
                    && !machine.lineCodes().contains(order.lineCode())) {
                add(issues, ERROR, "设备", "LINE_NOT_ALLOWED", task, machine.code(),
                        "设备不属于订单所在产线 " + order.lineCode());
            }
            if (order != null && sizeRank(machine.maxSize()) < sizeRank(order.sizeCode())) {
                add(issues, ERROR, "设备", "SIZE_EXCEEDED", task, machine.code(),
                        "设备行程/尺寸能力小于订单要求");
            }
            for (ResourceInterval downtime : input.downtime()) {
                if (machine.code().equals(downtime.resourceCode())
                        && overlaps(task.startAt(), task.endAt(), downtime.startAt(), downtime.endAt())) {
                    add(issues, ERROR, "设备", "MACHINE_DOWNTIME", task, machine.code(),
                            "任务落入设备停机/故障区间：" + nullToEmpty(downtime.reason()));
                }
            }
            if (!insideWorkWindows(calendar, input.slotMinutes(), task.startAt(), task.endAt())) {
                add(issues, ERROR, "时间", "OUTSIDE_WORK_WINDOW", task, machine.code(),
                        "任务超出班次/工作窗口，或跨过了非工作时段");
            }
        }

        if (person == null) {
            add(issues, ERROR, "人员", "UNKNOWN_PERSON", task, task.personCode(),
                    "任务使用了人员清单中不存在的人员");
        } else {
            if (machine != null && !person.qualifiedEquipmentCodes().contains(machine.code())) {
                add(issues, ERROR, "人员", "PERSON_NOT_QUALIFIED", task, person.code(),
                        "人员 " + person.code() + " 不具备设备 " + machine.code() + " 的操作资格");
            }
            for (ResourceInterval leave : input.leave()) {
                if (person.code().equals(leave.resourceCode())
                        && overlaps(task.startAt(), task.endAt(), leave.startAt(), leave.endAt())) {
                    add(issues, ERROR, "人员", "PERSON_LEAVE", task, person.code(),
                            "任务落入人员请假/不可用区间：" + nullToEmpty(leave.reason()));
                }
            }
        }
    }

    private static void validateOverlaps(
            List<ScheduledTask> tasks,
            boolean equipment,
            List<Issue> issues
    ) {
        Map<String, List<ScheduledTask>> byResource = new LinkedHashMap<>();
        for (ScheduledTask task : tasks) {
            if (!isAssigned(task)) {
                continue;
            }
            String code = equipment ? task.machineCode() : task.personCode();
            if (code == null) {
                continue;
            }
            byResource.computeIfAbsent(code, ignored -> new ArrayList<>()).add(task);
        }

        for (Map.Entry<String, List<ScheduledTask>> entry : byResource.entrySet()) {
            List<ScheduledTask> resourceTasks = entry.getValue();
            resourceTasks.sort(Comparator.comparing(ScheduledTask::startAt)
                    .thenComparing(ScheduledTask::endAt));
            for (int i = 0; i < resourceTasks.size(); i++) {
                ScheduledTask a = resourceTasks.get(i);
                for (int j = i + 1; j < resourceTasks.size(); j++) {
                    ScheduledTask b = resourceTasks.get(j);
                    if (!b.startAt().isBefore(a.endAt())) {
                        break;
                    }
                    if (a.startAt().isBefore(b.endAt()) && b.startAt().isBefore(a.endAt())) {
                        String category = equipment ? "设备" : "人员";
                        String code = equipment ? "EQUIPMENT_OVERLAP" : "PERSON_OVERLAP";
                        add(issues, ERROR, category, code, b, entry.getKey(),
                                category + " " + entry.getKey() + " 上两个任务时间重叠："
                                        + a.orderKey() + " 第 " + (a.opIndex() + 1) + " 道与 "
                                        + b.orderKey() + " 第 " + (b.opIndex() + 1) + " 道");
                    }
                }
            }
        }
    }

    private static boolean insideWorkWindows(
            SlotCalendar calendar,
            int slotMinutes,
            LocalDateTime start,
            LocalDateTime end
    ) {
        long startMinute = Scheduler.minute(start);
        long endMinute = Scheduler.minute(end);
        int startIndex = SlotCalendar.lowerBound(calendar.times, startMinute);
        long duration = Math.max(1, endMinute - startMinute);
        int slotCount = Math.max(1, (int) Math.ceil(duration / (double) slotMinutes));
        if (startIndex >= calendar.times.length
                || calendar.times[startIndex] != startMinute
                || startIndex + slotCount > calendar.times.length) {
            return false;
        }
        for (int offset = 0; offset < slotCount; offset++) {
            if (calendar.times[startIndex + offset] != startMinute + (long) offset * slotMinutes) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAssigned(ScheduledTask task) {
        return task.startAt() != null && task.endAt() != null
                && task.machineCode() != null && task.personCode() != null;
    }

    private static boolean overlaps(
            LocalDateTime aStart,
            LocalDateTime aEnd,
            LocalDateTime bStart,
            LocalDateTime bEnd
    ) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static int sizeRank(String size) {
        int index = SIZE_ORDER.indexOf(size);
        return index < 0 ? 1 : index + 1;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            ScheduledTask task,
            String resourceCode,
            String message
    ) {
        add(issues, severity, category, code, task.orderId(), task.orderKey(), task.opIndex(),
                resourceCode, task.startAt(), task.endAt(), message);
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            Order order,
            int opIndex,
            String resourceCode,
            String message
    ) {
        add(issues, severity, category, code, order.id(), order.orderKey(), opIndex,
                resourceCode, null, null, message);
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            long orderId,
            String orderKey,
            int opIndex,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String message
    ) {
        issues.add(new Issue(severity, category, code, orderId, orderKey, opIndex,
                resourceCode, startAt, endAt, message));
    }
}
