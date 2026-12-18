package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Metrics;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class OutcomeCalculator {
    private static final long DAY_MINUTES = 1440;

    private OutcomeCalculator() {
    }

    static Outcome calculate(
            ScheduleInput input,
            List<ScheduledTask> tasks,
            SlotCalendar calendar,
            byte[][] machineBlocked,
            byte[][] personBlocked,
            long now
    ) {
        int slot = input.slotMinutes();
        Map<Long, List<Order>> ordersById = new LinkedHashMap<>();
        for (Order order : input.orders()) {
            ordersById.computeIfAbsent(order.id(), ignored -> new ArrayList<>()).add(order);
        }

        List<OrderResult> orderResults = new ArrayList<>();
        for (List<Order> lots : ordersById.values()) {
            Order order = lots.getFirst();
            List<ScheduledTask> orderTasks = tasks.stream()
                    .filter(task -> task.orderId() == order.id() && !task.unassigned())
                    .toList();
            Map<Integer, Integer> remainingByOperation = new LinkedHashMap<>();
            for (Order lot : lots) {
                for (int i = 0; i < lot.operations().size(); i++) {
                    var op = lot.operations().get(i);
                    int remaining = Math.max(0, op.plannedQty() - op.completedQty());
                    remainingByOperation.merge(i, remaining, Integer::sum);
                }
            }
            int remaining = remainingByOperation.values().stream().mapToInt(Integer::intValue)
                    .max().orElse(0);
            LocalDateTime completion = orderTasks.stream()
                    .map(ScheduledTask::endAt)
                    .filter(java.util.Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);
            if (completion == null && remaining == 0) {
                completion = input.now();
            }
            LocalDateTime planningDueAt = order.effectiveDueAt();
            Long lateMinutes = completion == null
                    ? null : lateMinutes(completion, planningDueAt, slot);
            double dueInDays = Duration.between(input.now(), planningDueAt).toMinutes()
                    / (double) DAY_MINUTES;

            String risk;
            if (remaining <= 0) {
                risk = "done";
            } else if (completion == null || (lateMinutes != null && lateMinutes > 0)) {
                risk = "late";
            } else if (dueInDays <= 3) {
                risk = "urgent";
            } else if (dueInDays <= 7) {
                risk = "soon";
            } else {
                risk = "normal";
            }
            orderResults.add(new OrderResult(order, remaining, completion, lateMinutes, risk, orderTasks));
        }

        long windowEnd = now + 3 * DAY_MINUTES;
        List<Machine> machines = input.machines();
        List<Person> people = input.people();
        List<ResourceLoad> machineLoads = new ArrayList<>();
        for (int i = 0; i < machines.size(); i++) {
            Machine m = machines.get(i);
            machineLoads.add(load(m.code(), m.name(), m.group(), machineBlocked[i],
                    calendar, now, windowEnd, slot, tasks, true));
        }
        List<ResourceLoad> peopleLoads = new ArrayList<>();
        for (int i = 0; i < people.size(); i++) {
            Person p = people.get(i);
            peopleLoads.add(load(p.code(), p.name(), "person", personBlocked[i],
                    calendar, now, windowEnd, slot, tasks, false));
        }

        List<OrderResult> active = orderResults.stream().filter(o -> o.remainingQty() > 0).toList();
        int onTime = (int) active.stream()
                .filter(o -> o.completionAt() != null
                        && !o.completionAt().isAfter(o.order().effectiveDueAt()))
                .count();
        int late = (int) orderResults.stream().filter(o -> "late".equals(o.risk())).count();
        int due3 = dueCount(active, input.now(), 3);
        int due7 = dueCount(active, input.now(), 7);
        List<OrderResult> prepAlerts = orderResults.stream()
                .filter(o -> o.remainingQty() > 0 && (!o.order().materialReady() || !o.order().programReady()))
                .filter(o -> Duration.between(o.order().orderDate(), input.now()).toMinutes() >= 3 * DAY_MINUTES)
                .toList();
        List<ResourceLoad> bottlenecks = machineLoads.stream()
                .filter(load -> load.capacityMinutes() > 0 && load.utilization() >= .85
                        && !"qc".equals(load.group()))
                .toList();
        int altTasks = (int) tasks.stream().filter(ScheduledTask::alternative).count();
        long totalScheduled = tasks.stream().mapToLong(ScheduledTask::durationMinutes).sum();
        double onTimeRate = active.isEmpty() ? 1 : onTime / (double) active.size();

        Metrics metrics = new Metrics(
                orderResults.size(), active.size(), onTime, onTimeRate, late, due3, due7,
                prepAlerts.size(), bottlenecks.size(), altTasks, tasks.size(), totalScheduled,
                machineLoads, peopleLoads, bottlenecks, prepAlerts);
        return new Outcome(orderResults, machineLoads, peopleLoads, metrics);
    }

    private static int dueCount(List<OrderResult> orders, LocalDateTime now, int days) {
        LocalDateTime end = now.plusDays(days);
        return (int) orders.stream()
                .filter(o -> !o.dueAt().isBefore(now) && !o.dueAt().isAfter(end))
                .count();
    }

    private static Long lateMinutes(LocalDateTime completion, LocalDateTime due, int slot) {
        long diff = Duration.between(due, completion).toMinutes();
        if (diff <= 0) {
            return 0L;
        }
        return ((diff + slot - 1) / slot) * slot;
    }

    private static ResourceLoad load(
            String code,
            String name,
            String group,
            byte[] blocked,
            SlotCalendar calendar,
            long now,
            long windowEnd,
            int slot,
            List<ScheduledTask> tasks,
            boolean machine
    ) {
        int capacitySlots = 0;
        for (int i = SlotCalendar.lowerBound(calendar.times, now);
             i < calendar.times.length && calendar.times[i] < windowEnd; i++) {
            if (blocked[i] == 0) {
                capacitySlots++;
            }
        }
        int capacity = capacitySlots * slot;
        long scheduled = 0;
        for (ScheduledTask task : tasks) {
            boolean matches = machine ? code.equals(task.machineCode()) : code.equals(task.personCode());
            if (!matches || task.startAt() == null) {
                continue;
            }
            long start = Scheduler.minute(task.startAt());
            long end = Scheduler.minute(task.endAt());
            scheduled += Math.max(0, Math.min(end, windowEnd) - Math.max(start, now));
        }
        double utilization = capacity > 0 ? Math.min(1.2, scheduled / (double) capacity) : 0;
        return new ResourceLoad(code, name, group, capacity, scheduled, utilization);
    }

    record Outcome(
            List<OrderResult> orderResults,
            List<ResourceLoad> machineLoads,
            List<ResourceLoad> peopleLoads,
            Metrics metrics
    ) {
    }
}
