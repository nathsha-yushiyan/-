package com.machining.aps.demo;

import com.machining.aps.master.RouteTemplate;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DemoOrders {
    private static final Map<Integer, int[]> TIGHT_DUE = Map.of(
            1, new int[]{0, 18},
            19, new int[]{1, 18},
            22, new int[]{2, 12},
            24, new int[]{2, 12},
            26, new int[]{3, 12}
    );

    private DemoOrders() {
    }

    public static List<Order> initialOrders(LocalDateTime now, Map<String, RouteTemplate> routes) {
        List<Seed> seeds = new ArrayList<>();
        seeds.add(seed(1, "支座 A", 24, 1, 18, "housing").orderDay(-2).completed(4));
        seeds.add(seed(2, "壳体 B", 16, 1, 12, "shell").orderDay(-3));
        seeds.add(seed(3, "连接板 C", 52, 1, 12, "plate").size("medium").orderDay(-5).program(false).ready(1, 8));
        seeds.add(seed(4, "支架 D", 28, 2, 12, "housing").orderDay(-3).startOp(1));
        seeds.add(seed(5, "长梁 E", 12, 2, 18, "long").size("long").orderDay(-4));
        seeds.add(seed(6, "接头 F", 32, 2, 18, "shaft").orderDay(-2));
        seeds.add(seed(7, "面板 G", 36, 2, 12, "panel").size("medium").orderDay(-4).program(false).ready(0, 12));
        seeds.add(seed(8, "底座 H", 24, 3, 18, "base").size("medium").orderDay(-3));
        seeds.add(seed(9, "轴套 I", 40, 3, 12, "sleeve").orderDay(-2).completed(10));
        seeds.add(seed(10, "支座 J", 18, 3, 18, "housing").orderDay(-1).startOp(1));
        seeds.add(seed(11, "壳体 K", 14, 4, 18, "five").orderDay(-2));
        seeds.add(seed(12, "导轨 L", 20, 4, 18, "long").size("long").orderDay(-3));
        seeds.add(seed(13, "法兰 M", 36, 5, 18, "flange").size("medium").orderDay(-2));
        seeds.add(seed(14, "支架 N", 20, 5, 18, "housing").orderDay(-1));
        seeds.add(seed(15, "盖板 O", 44, 6, 18, "plate").size("medium").orderDay(-4).material(false).ready(2, 8));
        seeds.add(seed(16, "接头 P", 24, 6, 12, "shaft").orderDay(-2));
        seeds.add(seed(17, "连接板 Q", 60, 7, 18, "plate").size("medium").orderDay(-3));
        seeds.add(seed(18, "壳体 R", 12, 8, 18, "shell").orderDay(-1));
        seeds.add(seed(19, "支座 S", 32, 2, 12, "housing").orderDay(-2));
        seeds.add(seed(20, "连接板 T", 58, 2, 12, "plate").size("medium").orderDay(-4));
        seeds.add(seed(21, "接头 U", 36, 2, 18, "shaft").orderDay(-2));
        seeds.add(seed(22, "支架 V", 30, 3, 12, "housing").orderDay(-1));
        seeds.add(seed(23, "盖板 W", 50, 3, 18, "plate").size("medium").orderDay(-3));
        seeds.add(seed(24, "壳体 X", 18, 3, 12, "shell").orderDay(-2));
        seeds.add(seed(25, "法兰 Y", 42, 4, 12, "flange").size("medium").orderDay(-1));
        seeds.add(seed(26, "底座 Z", 26, 4, 18, "base").size("medium").orderDay(-2));

        return seeds.stream().map(seed -> seed.toOrder(now, routes)).toList();
    }

    public static Order urgentOrder(LocalDateTime now, RouteTemplate housing) {
        Order order = seed(27, "急件 支座", 48, 1, 12, "housing")
                .orderDay(0).toOrder(now, Map.of("housing", housing));
        return new Order(order.id(), "DEMO-URGENT", order.productName(), order.routeCode(),
                order.lineCode(), order.dueAt(), now, order.readyAt(), order.sizeCode(),
                order.materialReady(), order.programReady(), order.operations());
    }

    public static List<ResourceInterval> initialDowntime(LocalDateTime now) {
        LocalDateTime base = baseDate(now);
        return List.of(new ResourceInterval("M06", at(base, 1, 8), at(base, 1, 12), "计划保养"));
    }

    public static ResourceInterval m03Failure(LocalDateTime now) {
        return new ResourceInterval("M03", now, now.plusHours(36), "故障");
    }

    public static ResourceInterval p01Leave(LocalDateTime now) {
        return new ResourceInterval("P01", now, now.plusHours(48), "请假");
    }

    public static ScheduleInput input(
            LocalDateTime now,
            List<Order> orders,
            List<ResourceInterval> downtime,
            List<ResourceInterval> leave
    ) {
        List<Machine> machines = DemoMasterData.machines();
        List<Person> people = DemoMasterData.people(machines);
        LocalDateTime base = baseDate(now);
        List<WorkWindow> windows = new ArrayList<>();
        for (int d = 0; d < 21; d++) {
            windows.add(new WorkWindow(at(base, d, 8), at(base, d + 1, 4)));
        }
        return new ScheduleInput(now, 30, 21, machines, people, orders, downtime, leave,
                windows, DemoMasterData.allowedGroups());
    }

    public static Map<String, RouteTemplate> routeMap() {
        Map<String, RouteTemplate> result = new LinkedHashMap<>();
        for (RouteTemplate route : DemoMasterData.routes()) {
            result.put(route.code(), route);
        }
        return result;
    }

    private static Seed seed(int id, String product, int qty, int dueDay, int dueHour, String route) {
        return new Seed(id, product, qty, dueDay, dueHour, route, "small", -2, 0, 0,
                true, true, null, null);
    }

    private static LocalDateTime baseDate(LocalDateTime now) {
        return now.toLocalDate().atStartOfDay();
    }

    private static LocalDateTime at(LocalDateTime base, int dayOffset, int hour) {
        return base.plusDays(dayOffset).withHour(hour).withMinute(0).withSecond(0).withNano(0);
    }

    private record Seed(
            int id,
            String product,
            int qty,
            int dueDay,
            int dueHour,
            String route,
            String size,
            int orderDay,
            int startOp,
            int completed,
            boolean materialReady,
            boolean programReady,
            Integer readyDay,
            Integer readyHour
    ) {
        Seed size(String value) {
            return with(value, orderDay, startOp, completed, materialReady, programReady, readyDay, readyHour);
        }

        Seed orderDay(int value) {
            return with(size, value, startOp, completed, materialReady, programReady, readyDay, readyHour);
        }

        Seed startOp(int value) {
            return with(size, orderDay, value, completed, materialReady, programReady, readyDay, readyHour);
        }

        Seed completed(int value) {
            return with(size, orderDay, startOp, value, materialReady, programReady, readyDay, readyHour);
        }

        Seed material(boolean value) {
            return with(size, orderDay, startOp, completed, value, programReady, readyDay, readyHour);
        }

        Seed program(boolean value) {
            return with(size, orderDay, startOp, completed, materialReady, value, readyDay, readyHour);
        }

        Seed ready(int day, int hour) {
            return with(size, orderDay, startOp, completed, materialReady, programReady, day, hour);
        }

        private Seed with(
                String sizeValue,
                int orderDayValue,
                int startOpValue,
                int completedValue,
                boolean materialValue,
                boolean programValue,
                Integer readyDayValue,
                Integer readyHourValue
        ) {
            return new Seed(id, product, qty, dueDay, dueHour, route, sizeValue, orderDayValue,
                    startOpValue, completedValue, materialValue, programValue, readyDayValue, readyHourValue);
        }

        Order toOrder(LocalDateTime now, Map<String, RouteTemplate> routes) {
            LocalDateTime base = baseDate(now);
            int[] tight = TIGHT_DUE.get(id);
            int actualDueDay = tight == null ? dueDay : tight[0];
            int actualDueHour = tight == null ? dueHour : tight[1];
            LocalDateTime readyAt = readyDay == null
                    ? now : at(base, readyDay, readyHour == null ? 8 : readyHour);
            RouteTemplate template = routes.get(route);
            List<Operation> operations = new ArrayList<>();
            for (RouteTemplate.OperationTemplate op : template.operations()) {
                int done = op.seq() < startOp ? qty : completed;
                operations.add(new Operation(op.seq(), op.name(), op.group(),
                        op.setupMinutes(), op.unitMinutes(), qty, done,
                        false, false, null, null));
            }
            return new Order(id, String.format("DEMO-%03d", id), product, route, routeLine(template),
                    at(base, actualDueDay, actualDueHour), at(base, orderDay, 9), readyAt,
                    size, materialReady, programReady, List.copyOf(operations));
        }

        private String routeLine(RouteTemplate template) {
            return template.lineCode();
        }
    }
}
