package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.demo.DemoOrders;
import com.machining.aps.master.RouteTemplate;
import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SchedulerGoldenTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, RouteTemplate> routes = DemoOrders.routeMap();

    @Test
    void matchesVerifiedBrowserBaselineAndExceptionScenarios() throws IOException {
        JsonNode golden = readGolden();
        List<com.machining.aps.schedule.ScheduleModels.Order> baseOrders = DemoOrders.initialOrders(NOW, routes);
        List<ResourceInterval> down = DemoOrders.initialDowntime(NOW);
        ScheduleResult base = schedule(baseOrders, down, List.of());

        assertResult("baseline", golden.path("baseline"), base);

        List<com.machining.aps.schedule.ScheduleModels.Order> urgentOrders = new ArrayList<>(baseOrders);
        urgentOrders.add(DemoOrders.urgentOrder(NOW, routes.get("housing")));
        Scenario urgent = scenario(urgentOrders, down, List.of(), base);
        assertScenario("urgent", golden.path("urgent"), urgent);

        List<ResourceInterval> failureDown = new ArrayList<>(down);
        failureDown.add(DemoOrders.m03Failure(NOW));
        Scenario failure = scenario(baseOrders, failureDown, List.of(), base);
        assertScenario("equipmentFailure", golden.path("equipmentFailure"), failure);

        Scenario leave = scenario(baseOrders, down, List.of(DemoOrders.p01Leave(NOW)), base);
        assertScenario("personLeave", golden.path("personLeave"), leave);
    }

    @Test
    void neverDoubleBooksMachineOrPersonAndKeepsOperationOrder() {
        ScheduleResult result = schedule(DemoOrders.initialOrders(NOW, routes),
                DemoOrders.initialDowntime(NOW), List.of());
        List<ScheduledTask> assigned = result.tasks().stream().filter(t -> t.startAt() != null).toList();
        for (int i = 0; i < assigned.size(); i++) {
            for (int j = i + 1; j < assigned.size(); j++) {
                ScheduledTask a = assigned.get(i);
                ScheduledTask b = assigned.get(j);
                boolean overlap = a.startAt().isBefore(b.endAt()) && b.startAt().isBefore(a.endAt());
                if (overlap) {
                    assertThat(a.machineCode()).as("machine overlap %s %s", a.orderKey(), b.orderKey())
                            .isNotEqualTo(b.machineCode());
                    assertThat(a.personCode()).as("person overlap %s %s", a.orderKey(), b.orderKey())
                            .isNotEqualTo(b.personCode());
                }
            }
        }
        for (OrderResult order : result.orderResults()) {
            for (int i = 1; i < order.tasks().size(); i++) {
                assertThat(order.tasks().get(i).startAt())
                        .isAfterOrEqualTo(order.tasks().get(i - 1).endAt());
            }
        }
    }

    private Scenario scenario(
            List<com.machining.aps.schedule.ScheduleModels.Order> orders,
            List<ResourceInterval> down,
            List<ResourceInterval> leave,
            ScheduleResult base
    ) {
        ScheduleResult current = schedule(orders, down, leave);
        return new Scenario(current, Scheduler.compare(base, current));
    }

    private ScheduleResult schedule(
            List<com.machining.aps.schedule.ScheduleModels.Order> orders,
            List<ResourceInterval> down,
            List<ResourceInterval> leave
    ) {
        ScheduleInput input = DemoOrders.input(NOW, orders, down, leave);
        return Scheduler.schedule(input);
    }

    private void assertScenario(String name, JsonNode expected, Scenario actual) {
        assertResult(name, expected.path("result"), actual.result());
        JsonNode comparison = expected.path("comparison");
        assertThat(actual.comparison().changed()).as(name + " changed")
                .isEqualTo(comparison.path("changed").asInt());
        assertThat(actual.comparison().machineChanges()).as(name + " machineChanges")
                .isEqualTo(comparison.path("machineChanges").asInt());
        assertThat(actual.comparison().startChanges()).as(name + " startChanges")
                .isEqualTo(comparison.path("startChanges").asInt());
        assertThat(actual.comparison().impacts()).hasSize(comparison.path("impacts").size());
        for (int i = 0; i < actual.comparison().impacts().size(); i++) {
            JsonNode e = comparison.path("impacts").get(i);
            var a = actual.comparison().impacts().get(i);
            String label = name + " impact " + i;
            assertThat(a.orderKey()).as(label).isEqualTo(e.path("orderKey").asText());
            assertThat(a.beforeCompletionAt()).as(label).isEqualTo(time(e.path("beforeCompletionAt")));
            assertThat(a.afterCompletionAt()).as(label).isEqualTo(time(e.path("afterCompletionAt")));
            assertThat(a.deltaMinutes()).as(label).isEqualTo(nullableLong(e.path("deltaMinutes")));
            assertThat(a.beforeLateMinutes()).as(label).isEqualTo(e.path("beforeLateMinutes").asLong());
            assertThat(a.afterLateMinutes()).as(label).isEqualTo(e.path("afterLateMinutes").asLong());
        }
    }

    private void assertResult(String name, JsonNode expected, ScheduleResult actual) {
        JsonNode metrics = expected.path("metrics");
        assertThat(actual.tasks()).hasSize(metrics.path("totalTasks").asInt());
        assertThat(actual.metrics().total()).isEqualTo(metrics.path("total").asInt());
        assertThat(actual.metrics().active()).isEqualTo(metrics.path("active").asInt());
        assertThat(actual.metrics().onTime()).isEqualTo(metrics.path("onTime").asInt());
        assertThat(actual.metrics().onTimeRate()).isCloseTo(metrics.path("onTimeRate").asDouble(), within(1e-9));
        assertThat(actual.metrics().late()).isEqualTo(metrics.path("late").asInt());
        assertThat(actual.metrics().due3()).isEqualTo(metrics.path("due3").asInt());
        assertThat(actual.metrics().due7()).isEqualTo(metrics.path("due7").asInt());
        assertThat(actual.metrics().prepAlertCount()).isEqualTo(metrics.path("prepAlertCount").asInt());
        assertThat(actual.metrics().bottleneckCount()).isEqualTo(metrics.path("bottleneckCount").asInt());
        assertThat(actual.metrics().altTasks()).isEqualTo(metrics.path("altTasks").asInt());
        assertThat(actual.metrics().totalTasks()).isEqualTo(metrics.path("totalTasks").asInt());
        assertThat(actual.metrics().totalScheduledMinutes()).isEqualTo(metrics.path("totalScheduled").asLong());

        assertThat(actual.tasks()).hasSize(expected.path("tasks").size());
        for (int i = 0; i < actual.tasks().size(); i++) {
            ScheduledTask a = actual.tasks().get(i);
            JsonNode e = expected.path("tasks").get(i);
            String label = name + " task " + i + " " + e.path("orderKey").asText() + "/" + e.path("opIndex").asInt();
            assertThat(a.orderKey()).as(label).isEqualTo(e.path("orderKey").asText());
            assertThat(a.opIndex()).as(label).isEqualTo(e.path("opIndex").asInt());
            assertThat(a.startAt()).as(label).isEqualTo(time(e.path("startAt")));
            assertThat(a.endAt()).as(label).isEqualTo(time(e.path("endAt")));
            assertThat(a.machineCode()).as(label + " actualTask=" + a).isEqualTo(text(e.path("machineCode")));
            assertThat(a.personCode()).as(label + " actualTask=" + a).isEqualTo(text(e.path("personCode")));
            assertThat(a.durationMinutes()).as(label).isEqualTo(e.path("durationMinutes").asInt());
            assertThat(a.standardDurationMinutes()).as(label).isEqualTo(e.path("standardDurationMinutes").asInt());
            assertThat(a.qty()).as(label).isEqualTo(e.path("qty").asInt());
            assertThat(a.preferred()).as(label).isEqualTo(e.path("preferred").asBoolean());
            assertThat(a.alternative()).as(label).isEqualTo(e.path("alt").asBoolean());
            assertThat(a.unassigned()).as(label).isEqualTo(e.path("unassigned").asBoolean());
        }

        assertThat(actual.orderResults()).hasSize(expected.path("orders").size());
        for (int i = 0; i < actual.orderResults().size(); i++) {
            OrderResult a = actual.orderResults().get(i);
            JsonNode e = expected.path("orders").get(i);
            String label = name + " order " + e.path("orderKey").asText();
            assertThat(a.orderKey()).as(label).isEqualTo(e.path("orderKey").asText());
            assertThat(a.remainingQty()).as(label).isEqualTo(e.path("remaining").asInt());
            assertThat(a.completionAt()).as(label).isEqualTo(time(e.path("completionAt")));
            assertThat(a.lateMinutes()).as(label).isEqualTo(nullableLong(e.path("lateMinutes")));
            assertThat(a.risk()).as(label).isEqualTo(e.path("risk").asText());
        }
        assertLoads(name + " machines", expected.path("machineLoads"), actual.machineLoads());
        assertLoads(name + " people", expected.path("peopleLoads"), actual.peopleLoads());
    }

    private void assertLoads(String name, JsonNode expected, List<ResourceLoad> actual) {
        assertThat(actual).hasSize(expected.size());
        for (int i = 0; i < actual.size(); i++) {
            ResourceLoad a = actual.get(i);
            JsonNode e = expected.get(i);
            assertThat(a.code()).as(name + i).isEqualTo(e.path("code").asText());
            assertThat(a.capacityMinutes()).as(name + i).isEqualTo(e.path("capacityMinutes").asInt());
            assertThat(a.scheduledMinutes()).as(name + i).isEqualTo(e.path("scheduledMinutes").asLong());
            assertThat(a.utilization()).as(name + i).isCloseTo(e.path("utilization").asDouble(), within(1e-9));
        }
    }

    private JsonNode readGolden() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/demo-golden.json")) {
            assertThat(input).isNotNull();
            return objectMapper.readTree(input);
        }
    }

    private static String text(JsonNode node) {
        return node.isNull() ? null : node.asText();
    }

    private static LocalDateTime time(JsonNode node) {
        String value = text(node);
        return value == null ? null : LocalDateTime.parse(value);
    }

    private static Long nullableLong(JsonNode node) {
        return node.isNull() ? null : node.asLong();
    }

    private record Scenario(ScheduleResult result, Comparison comparison) {
    }
}
