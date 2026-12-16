package com.yimu.aps.schedule;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yimu.aps.audit.AuditService;
import com.yimu.aps.auth.CurrentUser;
import com.yimu.aps.common.ApiException;
import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.schedule.ScheduleDtos.DetailView;
import com.yimu.aps.schedule.ScheduleDtos.MetricsView;
import com.yimu.aps.schedule.ScheduleDtos.OrderOutcomeView;
import com.yimu.aps.schedule.ScheduleDtos.PreviewRequest;
import com.yimu.aps.schedule.ScheduleDtos.RunView;
import com.yimu.aps.schedule.ScheduleDtos.TaskView;
import com.yimu.aps.schedule.ScheduleInputAssembler.Assembly;
import com.yimu.aps.schedule.ScheduleInputAssembler.OperationKey;
import com.yimu.aps.schedule.ScheduleModels.Comparison;
import com.yimu.aps.schedule.ScheduleModels.OrderImpact;
import com.yimu.aps.schedule.ScheduleModels.OrderResult;
import com.yimu.aps.schedule.ScheduleModels.ScheduleResult;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;
import com.yimu.aps.schedule.SchedulePersistence.ScheduleRunRow;
import com.yimu.aps.schedule.SchedulePersistence.ScheduleTaskRow;
import com.yimu.aps.schedule.ScheduleValidator.Report;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@Transactional(readOnly = true)
public class ScheduleService {
    private static final TypeReference<List<OrderOutcomeView>> OUTCOME_LIST = new TypeReference<>() {
    };

    private final ScheduleMapper scheduleMapper;
    private final ScheduleInputAssembler assembler;
    private final BusinessClock clock;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;

    public ScheduleService(
            ScheduleMapper scheduleMapper,
            ScheduleInputAssembler assembler,
            BusinessClock clock,
            ObjectMapper objectMapper,
            AuditService auditService
    ) {
        this.scheduleMapper = scheduleMapper;
        this.assembler = assembler;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
    }

    @Transactional
    public DetailView preview(PreviewRequest request) {
        Assembly assembly = assembler.assemble();
        ScheduleResult result = Scheduler.schedule(assembly.input());
        Report validation = ScheduleValidator.validate(assembly.input(), result.tasks());
        String triggerType = request.triggerType() == null ? "MANUAL" : request.triggerType();
        Long parentRunId = resolveParentRunId(request.parentRunId());

        String parametersJson = writeJson(Map.of(
                "now", assembly.input().now().toString(),
                "slotMinutes", assembly.input().slotMinutes(),
                "horizonDays", assembly.input().horizonDays(),
                "source", "database"
        ));
        ScheduleRunRow run = new ScheduleRunRow(0, parentRunId, triggerType, "DRAFT", false,
                parametersJson,
                writeJson(MetricsView.from(result.metrics())),
                writeJson(result.orderResults().stream().map(OrderOutcomeView::from).toList()),
                writeJson(validation),
                request.note(), CurrentUser.idOrNull(), null, null);
        scheduleMapper.insertRun(run);
        long runId = scheduleMapper.lastInsertId();

        for (ScheduledTask task : result.tasks()) {
            Long operationId = assembly.operationIds().get(new OperationKey(task.orderId(), task.opIndex()));
            if (operationId == null) {
                throw new IllegalStateException("Missing order_operation mapping for order "
                        + task.orderId() + " opIndex " + task.opIndex());
            }
            scheduleMapper.insertTask(new ScheduleTaskRow(0, runId, task.orderId(), operationId,
                    task.opIndex(), task.orderKey(), task.name(), task.group(),
                    task.machineCode(), task.personCode(), task.startAt(), task.endAt(),
                    task.standardDurationMinutes(), task.durationMinutes(), task.qty(),
                    task.preferred(), task.alternative(), task.unassigned(), task.locked()));
        }
        auditService.record("SCHEDULE_PREVIEWED", "SCHEDULE_RUN", runId,
                Map.of("triggerType", triggerType, "taskCount", result.tasks().size()));
        return detail(runId);
    }

    public List<RunView> runs() {
        return scheduleMapper.selectRuns().stream().map(this::toRunView).toList();
    }

    public DetailView run(long id) {
        return detail(id);
    }

    public DetailView latest() {
        ScheduleRunRow row = scheduleMapper.selectLatestRun();
        if (row == null) {
            throw ApiException.notFound("还没有排产方案，请先生成试排");
        }
        return detail(row.id());
    }

    public DetailView currentPublished() {
        ScheduleRunRow row = scheduleMapper.selectPublishedRun();
        if (row == null) {
            throw ApiException.notFound("还没有已发布计划");
        }
        return detail(row.id());
    }

    public Comparison compare(long baseRunId, long currentRunId) {
        ScheduleRunRow base = requireRun(baseRunId);
        ScheduleRunRow current = requireRun(currentRunId);
        return compareRuns(base, current);
    }

    @Transactional
    public DetailView publish(long id, boolean acknowledgeUnassigned) {
        ScheduleRunRow run = requireRun(id);
        if ("ARCHIVED".equals(run.status())) {
            throw ApiException.conflict("RUN_ARCHIVED", "历史方案已归档，不能重新发布；请基于当前数据重新试排");
        }
        Report validation = readValidation(run.validationJson());
        if (validation == null) {
            throw ApiException.conflict("VALIDATION_MISSING",
                    "该历史版本没有排产校验快照，不能直接发布；请基于当前数据重新试排");
        }
        if (validation.errorCount() > 0) {
            throw ApiException.conflict("SCHEDULE_CONFLICTS",
                    "排产校验发现 " + validation.errorCount() + " 项硬冲突，不能发布；请重新试排或修正基础数据");
        }
        long unassigned = validation.issues().stream()
                .filter(issue -> "UNASSIGNED".equals(issue.code()))
                .count();
        if (unassigned > 0 && !acknowledgeUnassigned) {
            throw ApiException.conflict("UNASSIGNED_ACK_REQUIRED",
                    "本版本有 " + unassigned + " 道工序未排出；发布前必须明确确认该风险");
        }
        scheduleMapper.clearPublished();
        scheduleMapper.publishRun(id, clock.now());
        auditService.record("SCHEDULE_PUBLISHED", "SCHEDULE_RUN", id, Map.of(
                "acknowledgeUnassigned", acknowledgeUnassigned,
                "unassignedCount", unassigned));
        return detail(id);
    }

    @Transactional
    public DetailView setBaseline(long id) {
        requireRun(id);
        scheduleMapper.clearBaseline();
        scheduleMapper.setBaseline(id);
        auditService.record("BASELINE_SET", "SCHEDULE_RUN", id, Map.of());
        return detail(id);
    }

    private DetailView detail(long id) {
        ScheduleRunRow run = requireRun(id);
        List<TaskView> tasks = scheduleMapper.selectTasks(id).stream().map(TaskView::from).toList();
        List<OrderOutcomeView> outcomes = readOutcomes(run.orderResultsJson());
        Comparison comparison = null;
        if (run.parentRunId() != null) {
            ScheduleRunRow parent = scheduleMapper.selectRunById(run.parentRunId());
            if (parent != null) {
                comparison = compareRuns(parent, run);
            }
        }
        return new DetailView(toRunView(run), tasks, outcomes, comparison,
                readValidation(run.validationJson()));
    }

    private ScheduleRunRow requireRun(long id) {
        ScheduleRunRow run = scheduleMapper.selectRunById(id);
        if (run == null) {
            throw ApiException.notFound("排产方案不存在");
        }
        return run;
    }

    private Long resolveParentRunId(Long requestedParentId) {
        if (requestedParentId != null) {
            requireRun(requestedParentId);
            return requestedParentId;
        }
        ScheduleRunRow baseline = scheduleMapper.selectBaselineRun();
        if (baseline != null) {
            return baseline.id();
        }
        ScheduleRunRow published = scheduleMapper.selectPublishedRun();
        return published == null ? null : published.id();
    }

    private RunView toRunView(ScheduleRunRow row) {
        MetricsView metrics = null;
        if (row.metricsJson() != null && !row.metricsJson().isBlank()) {
            try {
                metrics = objectMapper.readValue(row.metricsJson(), MetricsView.class);
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Invalid metrics_json for schedule run " + row.id(), exception);
            }
        }
        return new RunView(row.id(), row.parentRunId(), row.triggerType(), row.status(),
                row.baseline(), row.note(), row.createdAt(), row.publishedAt(), metrics);
    }

    private List<OrderOutcomeView> readOutcomes(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, OUTCOME_LIST);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid order_results_json", exception);
        }
    }

    private Report readValidation(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Report.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid validation_json for schedule run", exception);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize schedule snapshot", exception);
        }
    }

    private Comparison compareRuns(ScheduleRunRow baseRun, ScheduleRunRow currentRun) {
        record TaskKey(long orderId, int opIndex) {
        }
        Map<TaskKey, ScheduleTaskRow> baseTasks = new HashMap<>();
        for (ScheduleTaskRow task : scheduleMapper.selectTasks(baseRun.id())) {
            baseTasks.put(new TaskKey(task.orderId(), task.opIndex()), task);
        }

        int changed = 0;
        int machineChanges = 0;
        int startChanges = 0;
        List<ScheduleTaskRow> currentTasks = scheduleMapper.selectTasks(currentRun.id());
        for (ScheduleTaskRow task : currentTasks) {
            ScheduleTaskRow before = baseTasks.get(new TaskKey(task.orderId(), task.opIndex()));
            if (before == null) {
                continue;
            }
            if (!Objects.equals(before.startAt(), task.startAt())
                    || !Objects.equals(before.equipmentCode(), task.equipmentCode())
                    || !Objects.equals(before.personCode(), task.personCode())) {
                changed++;
                if (!Objects.equals(before.equipmentCode(), task.equipmentCode())) {
                    machineChanges++;
                }
                if (!Objects.equals(before.startAt(), task.startAt())) {
                    startChanges++;
                }
            }
        }

        Map<Long, OrderOutcomeView> beforeByOrder = new LinkedHashMap<>();
        for (OrderOutcomeView outcome : readOutcomes(baseRun.orderResultsJson())) {
            beforeByOrder.put(outcome.orderId(), outcome);
        }
        List<OrderImpact> impacts = new ArrayList<>();
        for (OrderOutcomeView after : readOutcomes(currentRun.orderResultsJson())) {
            OrderOutcomeView before = beforeByOrder.get(after.orderId());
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
                        -Math.abs(impact.deltaMinutes() == null ? 0 : impact.deltaMinutes()))
                .thenComparingLong(OrderImpact::orderId));
        return new Comparison(changed, machineChanges, startChanges, impacts);
    }
}
