package com.yimu.aps.schedule;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yimu.aps.common.ApiException;
import com.yimu.aps.master.RouteTemplate;
import com.yimu.aps.schedule.ReplanDtos.ComparisonView;
import com.yimu.aps.schedule.ReplanDtos.FailureRequest;
import com.yimu.aps.schedule.ReplanDtos.ImpactView;
import com.yimu.aps.schedule.ReplanDtos.ReplanView;
import com.yimu.aps.schedule.ReplanDtos.UrgentRequest;
import com.yimu.aps.schedule.ScheduleDtos.LoadView;
import com.yimu.aps.schedule.ScheduleDtos.OrderOutcomeView;
import com.yimu.aps.schedule.ScheduleDtos.RunView;
import com.yimu.aps.schedule.ScheduleDtos.TaskView;
import com.yimu.aps.schedule.ScheduleModels.Comparison;
import com.yimu.aps.schedule.ScheduleModels.Machine;
import com.yimu.aps.schedule.ScheduleModels.Operation;
import com.yimu.aps.schedule.ScheduleModels.Order;
import com.yimu.aps.schedule.ScheduleModels.OrderResult;
import com.yimu.aps.schedule.ScheduleModels.ResourceInterval;
import com.yimu.aps.schedule.ScheduleModels.ResourceLoad;
import com.yimu.aps.schedule.ScheduleModels.ScheduleInput;
import com.yimu.aps.schedule.ScheduleModels.ScheduleResult;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ScheduleService {
    private static final Logger log = LoggerFactory.getLogger(ScheduleService.class);

    private final ScheduleInputFactory inputFactory;
    private final ScheduleRunRepository runRepository;
    private final ObjectMapper objectMapper;

    public ScheduleService(
            ScheduleInputFactory inputFactory,
            ScheduleRunRepository runRepository,
            ObjectMapper objectMapper
    ) {
        this.inputFactory = inputFactory;
        this.runRepository = runRepository;
        this.objectMapper = objectMapper;
    }

    public RunView run() {
        ScheduleInputFactory.BuiltInput built = inputFactory.build();
        ScheduleInput input = built.input();
        ScheduleResult result = Scheduler.schedule(input);
        Long runId = persistRun(result, built.operationIds(), "MANUAL");
        return toRunView(input, result, runId);
    }

    public ReplanView urgent(UrgentRequest request) {
        if (request == null) {
            throw ApiException.badRequest("缺少紧急订单参数");
        }
        String orderKey = trimToNull(request.orderKey());
        if (orderKey == null) {
            throw ApiException.badRequest("请填写紧急订单编号");
        }
        int quantity = request.quantity() == null ? 1 : request.quantity();
        if (quantity <= 0) {
            throw ApiException.badRequest("紧急订单数量必须大于 0");
        }
        if (request.dueAt() == null) {
            throw ApiException.badRequest("请选择紧急订单交期");
        }
        RouteTemplate route = inputFactory.findRoute(request.routeCode());
        if (route == null || route.operations().isEmpty()) {
            throw ApiException.badRequest("工艺路线不存在或没有工序");
        }

        ScheduleInputFactory.BuiltInput built = inputFactory.build();
        ScheduleInput baseInput = built.input();
        if (baseInput.orders().stream().anyMatch(order -> order.orderKey().equals(orderKey))) {
            throw ApiException.badRequest("订单编号已存在，紧急试算请使用新编号");
        }
        ScheduleResult base = Scheduler.schedule(baseInput);
        Order urgent = urgentOrder(request, route, orderKey, quantity, baseInput.now());
        ScheduleInput eventInput = withOrders(baseInput, urgent);
        LocalDateTime baselineAt = request.baselineAt() == null
                ? baseInput.now() : request.baselineAt();
        ScheduleInput fixedInput = withFixedBaseline(eventInput, base, baselineAt);
        ScheduleResult current = Scheduler.schedule(fixedInput);

        // 紧急单是模拟订单，尚未写入 sales_order，因此不写 schedule_task 外键记录。
        RunView runView = toRunView(fixedInput, current, null);
        return new ReplanView(runView, toComparison(base, current));
    }

    public ReplanView failure(FailureRequest request) {
        if (request == null) {
            throw ApiException.badRequest("缺少设备故障参数");
        }
        String machineCode = trimToNull(request.machineCode());
        if (machineCode == null) {
            throw ApiException.badRequest("请选择故障设备");
        }
        if (request.startAt() == null || request.endAt() == null
                || !request.endAt().isAfter(request.startAt())) {
            throw ApiException.badRequest("故障结束时间必须晚于开始时间");
        }

        ScheduleInputFactory.BuiltInput built = inputFactory.build();
        ScheduleInput baseInput = built.input();
        boolean knownMachine = baseInput.machines().stream()
                .anyMatch(machine -> machine.code().equals(machineCode));
        if (!knownMachine) {
            throw ApiException.badRequest("故障设备不在设备清单中");
        }
        ScheduleResult base = Scheduler.schedule(baseInput);
        ResourceInterval interval = new ResourceInterval(
                machineCode,
                request.startAt(),
                request.endAt(),
                trimToNull(request.reason()) == null ? "设备故障模拟" : request.reason().trim()
        );
        ScheduleInput eventInput = withDowntime(baseInput, interval);
        LocalDateTime baselineAt = request.baselineAt() == null
                ? baseInput.now() : request.baselineAt();
        ScheduleInput fixedInput = withFixedBaseline(eventInput, base, baselineAt);
        ScheduleResult current = Scheduler.schedule(fixedInput);
        Long runId = persistRun(current, built.operationIds(), "FAILURE");

        RunView runView = toRunView(fixedInput, current, runId);
        return new ReplanView(runView, toComparison(base, current));
    }

    private Order urgentOrder(
            UrgentRequest request,
            RouteTemplate route,
            String orderKey,
            int quantity,
            LocalDateTime now
    ) {
        List<Operation> operations = route.operations().stream()
                .map(template -> new Operation(
                        template.seq() + 1,
                        template.name(),
                        template.group(),
                        template.setupMinutes(),
                        template.unitMinutes(),
                        quantity,
                        0,
                        false,
                        false,
                        null,
                        null
                ))
                .toList();
        String productName = trimToNull(request.productName());
        if (productName == null) {
            productName = route.productName();
        }
        return new Order(
                -1L,
                orderKey,
                productName,
                route.code(),
                route.lineCode(),
                request.dueAt(),
                now,
                now,
                "small",
                true,
                true,
                operations
        );
    }

    private ScheduleInput withOrders(ScheduleInput source, Order urgent) {
        List<Order> orders = new ArrayList<>(source.orders());
        orders.add(urgent);
        return copyInput(source, orders, source.downtime());
    }

    private ScheduleInput withDowntime(ScheduleInput source, ResourceInterval interval) {
        List<ResourceInterval> downtime = new ArrayList<>(source.downtime());
        downtime.add(interval);
        return copyInput(source, source.orders(), downtime);
    }

    private ScheduleInput withFixedBaseline(
            ScheduleInput source,
            ScheduleResult baseline,
            LocalDateTime baselineAt
    ) {
        Map<TaskKey, ScheduledTask> baselineTasks = new LinkedHashMap<>();
        for (ScheduledTask task : baseline.tasks()) {
            baselineTasks.put(new TaskKey(task.orderId(), task.opIndex()), task);
        }

        List<Order> orders = new ArrayList<>();
        for (Order order : source.orders()) {
            List<Operation> operations = new ArrayList<>();
            for (int index = 0; index < order.operations().size(); index++) {
                Operation operation = order.operations().get(index);
                ScheduledTask task = baselineTasks.get(new TaskKey(order.id(), index));
                boolean fixed = task != null && task.startAt() != null
                        && (task.locked() || task.startAt().isBefore(baselineAt));
                if (fixed) {
                    operations.add(new Operation(
                            operation.seq(), operation.name(), operation.group(),
                            operation.setupMinutes(), operation.unitMinutes(),
                            operation.plannedQty(), operation.completedQty(),
                            operation.started(), true,
                            task.machineCode(), task.personCode(), task.startAt()
                    ));
                } else {
                    operations.add(operation);
                }
            }
            orders.add(new Order(
                    order.id(), order.orderKey(), order.productName(), order.routeCode(),
                    order.lineCode(), order.dueAt(), order.orderDate(), order.readyAt(),
                    order.sizeCode(), order.materialReady(), order.programReady(), operations
            ));
        }
        return copyInput(source, orders, source.downtime());
    }

    private ScheduleInput copyInput(
            ScheduleInput source,
            List<Order> orders,
            List<ResourceInterval> downtime
    ) {
        return new ScheduleInput(
                source.now(), source.slotMinutes(), source.horizonDays(),
                source.machines(), source.people(), orders, downtime, source.leave(),
                source.workWindows(), source.allowedGroups()
        );
    }

    private ComparisonView toComparison(ScheduleResult base, ScheduleResult current) {
        Comparison comparison = Scheduler.compare(base, current);
        List<ImpactView> impacts = comparison.impacts().stream()
                .map(impact -> new ImpactView(
                        impact.orderKey(),
                        impact.beforeCompletionAt(),
                        impact.afterCompletionAt(),
                        impact.deltaMinutes(),
                        impact.beforeLateMinutes(),
                        impact.afterLateMinutes()
                ))
                .toList();
        return new ComparisonView(
                comparison.changed(), comparison.machineChanges(),
                comparison.startChanges(), impacts
        );
    }

    private RunView toRunView(ScheduleInput input, ScheduleResult result, Long runId) {
        List<TaskView> tasks = result.tasks().stream().map(ScheduleService::toTaskView).toList();
        List<OrderOutcomeView> orders = result.orderResults().stream()
                .map(ScheduleService::toOrderView)
                .toList();
        List<LoadView> loads = result.machineLoads().stream()
                .map(ScheduleService::toLoadView)
                .toList();
        int assigned = (int) tasks.stream().filter(task -> task.startAt() != null).count();
        int lateOrders = (int) orders.stream()
                .filter(order -> order.lateMinutes() != null && order.lateMinutes() > 0)
                .count();

        return new RunView(
                input.now(),
                runId,
                input.orders().size(),
                tasks.size(),
                assigned,
                tasks.size() - assigned,
                lateOrders,
                result.metrics().due3(),
                result.metrics().due7(),
                result.metrics().onTimeRate(),
                tasks,
                orders,
                loads
        );
    }

    public List<ScheduleHistoryDtos.RunSummary> recentRuns() {
        return runRepository.findRecentRuns();
    }

    public ScheduleHistoryDtos.RunDetail runDetail(long runId) {
        ScheduleHistoryDtos.RunDetail detail = runRepository.findRunDetail(runId);
        if (detail == null) {
            throw ApiException.notFound("排产运行记录不存在");
        }
        return detail;
    }

    private Long persistRun(
            ScheduleResult result,
            Map<ScheduleInputFactory.OperationKey, Long> operationIds,
            String triggerType
    ) {
        try {
            String metricsJson = objectMapper.writeValueAsString(result.metrics());
            return runRepository.save(
                    result, operationIds, triggerType,
                    "{\"source\":\"mysql\"}", metricsJson
            );
        } catch (Exception exc) {
            log.warn("排产结果已生成，但写入 schedule_run/schedule_task 失败：{}", exc.getMessage());
            return null;
        }
    }

    private static TaskView toTaskView(ScheduledTask task) {
        return new TaskView(
                task.orderId(), task.orderKey(), task.opIndex(), task.name(), task.group(),
                task.machineCode(), task.personCode(), task.startAt(), task.endAt(),
                task.durationMinutes(), task.qty(), task.preferred(), task.alternative(),
                task.unassigned(), task.locked()
        );
    }

    private static OrderOutcomeView toOrderView(OrderResult order) {
        return new OrderOutcomeView(
                order.orderId(), order.orderKey(), order.remainingQty(),
                order.dueAt(), order.completionAt(), order.lateMinutes(), order.risk()
        );
    }

    private static LoadView toLoadView(ResourceLoad load) {
        return new LoadView(
                load.code(), load.name(), load.group(), load.capacityMinutes(),
                load.scheduledMinutes(), load.utilization(), load.utilization() >= 0.9
        );
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private record TaskKey(long orderId, int operationIndex) {
    }
}
