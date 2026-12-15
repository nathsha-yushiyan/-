package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ScheduleModels.Comparison;
import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.OrderImpact;
import com.yimu.aps.schedule.ScheduleModels.OrderResult;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Person;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.ScheduleResult;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;
import com.yimu.aps.schedule.SlotCalendar.Candidate;

import java.util.HashMap;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Finite-capacity job-shop scheduling rules, independent of Spring and the database. */
public final class Scheduler {
    private static final LocalDateTime EPOCH = LocalDateTime.of(2020, 1, 1, 0, 0);
    private static final long DAY_MINUTES = 1440;
    private static final List<String> SIZE_ORDER = List.of("small", "medium", "long");

    private record TaskKey(long orderId, int opIndex) {
    }

    private Scheduler() {
    }

    public static ScheduleResult schedule(ScheduleInput input) {
        int slot = input.slotMinutes();
        long now = minute(input.now());
        List<Machine> machines = input.machines();
        List<Person> people = input.people();
        SlotCalendar calendar = SlotCalendar.build(input.workWindows(), slot);
        int n = calendar.times.length;

        Map<String, Integer> machineIndex = indexByCode(machines.stream().map(Machine::code).toList());
        Map<String, Integer> personIndex = indexByCode(people.stream().map(Person::code).toList());
        byte[][] machineBusy = new byte[machines.size()][n];
        byte[][] personBusy = new byte[people.size()][n];
        byte[][] machineBlocked = calendar.blocked(
                machines.size(), machineIndex, input.downtime(), slot);
        byte[][] personBlocked = calendar.blocked(
                people.size(), personIndex, input.leave(), slot);

        // 重排时先把基准计划中要求固定的工序原样占用，避免其他任务挤进它们的设备/人员时段。
        Map<TaskKey, ScheduledTask> fixedByKey = new LinkedHashMap<>();
        List<ScheduledTask> tasks = new ArrayList<>();
        for (Order order : input.orders()) {
            for (int opIndex = 0; opIndex < order.operations().size(); opIndex++) {
                Operation operation = order.operations().get(opIndex);
                if (operation.complete() || operation.fixedStartAt() == null) {
                    continue;
                }
                Integer machine = machineIndex.get(operation.fixedEquipmentCode());
                Integer person = personIndex.get(operation.fixedPersonCode());
                if (machine == null || person == null) {
                    continue;
                }
                int duration = (int) Math.ceil(operationDuration(operation));
                int slotCount = Math.max(1, (int) Math.ceil(duration / (double) slot));
                long fixedMinute = minute(operation.fixedStartAt());
                int startIndex = SlotCalendar.lowerBound(calendar.times, fixedMinute);
                if (startIndex >= n || calendar.times[startIndex] != fixedMinute
                        || startIndex + slotCount > n) {
                    continue;
                }
                for (int k = 0; k < slotCount; k++) {
                    machineBusy[machine][startIndex + k] = 1;
                    personBusy[person][startIndex + k] = 1;
                }
                LocalDateTime start = time(calendar.times[startIndex]);
                LocalDateTime end = time(calendar.times[startIndex + slotCount - 1] + slot);
                int remainingQty = Math.max(0, operation.plannedQty() - operation.completedQty());
                boolean preferred = machines.get(machine).group().equals(operation.group());
                ScheduledTask fixed = new ScheduledTask(
                        order.id(), order.orderKey(), opIndex, operation.name(), operation.group(),
                        machines.get(machine).code(), people.get(person).code(), start, end,
                        slotCount * slot, duration, remainingQty, operation.setupMinutes(),
                        operation.unitMinutes(), preferred, !preferred, false, true
                );
                tasks.add(fixed);
                fixedByKey.put(new TaskKey(order.id(), opIndex), fixed);
            }
        }

        List<Order> sortedOrders = new ArrayList<>(input.orders());
        sortedOrders.sort(Comparator.comparing(Order::dueAt)
                .thenComparing(Order::orderDate)
                .thenComparing(Order::orderKey));

        for (Order order : sortedOrders) {
            List<Operation> operations = order.operations();
            long earliest = Math.max(now, minute(order.readyAt() == null ? input.now() : order.readyAt()));
            double[] durations = new double[operations.size()];
            for (int i = 0; i < operations.size(); i++) {
                durations[i] = operationDuration(operations.get(i));
            }

            for (int opIndex = 0; opIndex < operations.size(); opIndex++) {
                Operation operation = operations.get(opIndex);
                if (operation.complete()) {
                    continue;
                }
                ScheduledTask fixed = fixedByKey.get(new TaskKey(order.id(), opIndex));
                if (fixed != null) {
                    earliest = Math.max(earliest, minute(fixed.endAt()));
                    continue;
                }
                int duration = (int) Math.ceil(durations[opIndex]);
                int slotCount = Math.max(1, (int) Math.ceil(duration / (double) slot));
                double laterMinutes = 0;
                for (int j = opIndex + 1; j < operations.size(); j++) {
                    if (!operations.get(j).complete()) {
                        laterMinutes += durations[j];
                    }
                }
                long operationDeadline = minute(order.dueAt()) - Math.round(laterMinutes);
                List<String> allowedGroups = input.allowedGroups()
                        .getOrDefault(operation.group(), List.of(operation.group()));
                int orderSizeRank = sizeRank(order.sizeCode());

                Candidate bestPreferred = null;
                Candidate bestAny = null;
                for (int mi = 0; mi < machines.size(); mi++) {
                    Machine machine = machines.get(mi);
                    if (!allowedGroups.contains(machine.group())) {
                        continue;
                    }
                    if (!"qc".equals(machine.group()) && !machine.lineCodes().contains(order.lineCode())) {
                        continue;
                    }
                    if (sizeRank(machine.maxSize()) < orderSizeRank) {
                        continue;
                    }
                    if ((operation.started() || operation.locked()) && operation.fixedEquipmentCode() != null
                            && !Objects.equals(operation.fixedEquipmentCode(), machine.code())) {
                        continue;
                    }
                    for (int pi = 0; pi < people.size(); pi++) {
                        Person person = people.get(pi);
                        if (!person.qualifiedEquipmentCodes().contains(machine.code())) {
                            continue;
                        }
                        if ((operation.started() || operation.locked()) && operation.fixedPersonCode() != null
                                && !Objects.equals(operation.fixedPersonCode(), person.code())) {
                            continue;
                        }
                        Candidate candidate = calendar.find(
                                machineBusy[mi], personBusy[pi], machineBlocked[mi], personBlocked[pi],
                                earliest, slotCount, mi, pi, machine.group().equals(operation.group()));
                        if (candidate == null) {
                            continue;
                        }
                        if (bestAny == null || candidate.end() < bestAny.end()
                                || (candidate.end() == bestAny.end()
                                && candidate.preferred() && !bestAny.preferred())) {
                            bestAny = candidate;
                        }
                        if (candidate.preferred()
                                && (bestPreferred == null || candidate.end() < bestPreferred.end())) {
                            bestPreferred = candidate;
                        }
                    }
                }

                Candidate chosen;
                if (bestPreferred != null && bestPreferred.end() <= operationDeadline) {
                    chosen = bestPreferred;
                } else if (bestPreferred != null) {
                    chosen = bestAny != null && bestAny.end() < bestPreferred.end() - slot
                            ? bestAny : bestPreferred;
                } else {
                    chosen = bestAny;
                }

                int remainingQty = Math.max(0, operation.plannedQty() - operation.completedQty());
                if (chosen == null) {
                    tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                            operation.name(), operation.group(), null, null, null, null,
                            duration, duration, remainingQty, operation.setupMinutes(),
                            operation.unitMinutes(), false, false, true,
                            operation.locked() || operation.started()));
                    earliest = now + input.horizonDays() * DAY_MINUTES;
                    continue;
                }

                for (int k = 0; k < slotCount; k++) {
                    int index = chosen.startIndex() + k;
                    machineBusy[chosen.machineIndex()][index] = 1;
                    personBusy[chosen.personIndex()][index] = 1;
                }
                LocalDateTime start = time(calendar.times[chosen.startIndex()]);
                LocalDateTime end = time(calendar.times[chosen.endIndex()] + slot);
                tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                        operation.name(), operation.group(),
                        machines.get(chosen.machineIndex()).code(),
                        people.get(chosen.personIndex()).code(), start, end,
                        slotCount * slot, duration, remainingQty,
                        operation.setupMinutes(), operation.unitMinutes(), chosen.preferred(),
                        !chosen.preferred(), false, operation.locked() || operation.started()));
                earliest = minute(end);
            }
        }

        OutcomeCalculator.Outcome outcome = OutcomeCalculator.calculate(
                input, tasks, calendar, machineBlocked, personBlocked, now);
        return new ScheduleResult(tasks, outcome.orderResults(), outcome.machineLoads(),
                outcome.peopleLoads(), outcome.metrics());
    }

    public static Comparison compare(ScheduleResult base, ScheduleResult current) {
        record TaskKey(long orderId, int opIndex) {
        }
        Map<TaskKey, ScheduledTask> baseMap = new HashMap<>();
        for (ScheduledTask task : base.tasks()) {
            baseMap.put(new TaskKey(task.orderId(), task.opIndex()), task);
        }
        int changed = 0;
        int machineChanges = 0;
        int startChanges = 0;
        for (ScheduledTask task : current.tasks()) {
            ScheduledTask before = baseMap.get(new TaskKey(task.orderId(), task.opIndex()));
            if (before == null) {
                continue;
            }
            if (!Objects.equals(before.startAt(), task.startAt())
                    || !Objects.equals(before.machineCode(), task.machineCode())
                    || !Objects.equals(before.personCode(), task.personCode())) {
                changed++;
                if (!Objects.equals(before.machineCode(), task.machineCode())) {
                    machineChanges++;
                }
                if (!Objects.equals(before.startAt(), task.startAt())) {
                    startChanges++;
                }
            }
        }

        List<OrderImpact> impacts = new ArrayList<>();
        for (OrderResult after : current.orderResults()) {
            OrderResult before = base.orderResults().stream()
                    .filter(o -> o.orderId() == after.orderId()).findFirst().orElse(null);
            if (before == null) {
                continue;
            }
            Long delta = before.completionAt() != null && after.completionAt() != null
                    ? Duration.between(before.completionAt(), after.completionAt()).toMinutes() : null;
            long beforeLate = before.lateMinutes() == null ? 0 : before.lateMinutes();
            long afterLate = after.lateMinutes() == null ? 0 : after.lateMinutes();
            if (Math.abs(delta == null ? 0 : delta) >= 30 || beforeLate != afterLate) {
                impacts.add(new OrderImpact(after.orderId(), after.orderKey(),
                        before.completionAt(), after.completionAt(), delta, beforeLate, afterLate));
            }
        }
        impacts.sort(Comparator.comparingLong((OrderImpact impact) ->
                -Math.abs(impact.deltaMinutes() == null ? 0 : impact.deltaMinutes())));
        return new Comparison(changed, machineChanges, startChanges, impacts);
    }

    public static long minute(LocalDateTime value) {
        return Duration.between(EPOCH, value).toMinutes();
    }

    public static LocalDateTime time(long minute) {
        return EPOCH.plusMinutes(minute);
    }

    private static double operationDuration(Operation operation) {
        int remaining = Math.max(0, operation.plannedQty() - operation.completedQty());
        double setup = operation.started() ? 0 : operation.setupMinutes();
        return Math.ceil(setup + remaining * operation.unitMinutes());
    }

    private static int sizeRank(String size) {
        int index = SIZE_ORDER.indexOf(size);
        return index < 0 ? 1 : index + 1;
    }

    private static Map<String, Integer> indexByCode(List<String> codes) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < codes.size(); i++) {
            result.put(codes.get(i), i);
        }
        return result;
    }
}
