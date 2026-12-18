package com.machining.aps.kpi;

import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class KpiApiIntegrationTest {
    private static final String FROM = "2030-01-01";
    private static final String TO = "2030-01-31";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderService orderService;

    @Test
    void knownVirtualOrderReconcilesDeliveryProductionAndCsvExport() throws Exception {
        Fixture fixture = createKnownFacts();

        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.receivedBatchCount.value").value(2))
                .andExpect(jsonPath("$.metrics.actualOnTimeDeliveryRate.value").value(50.00))
                .andExpect(jsonPath("$.metrics.lateOrderCount.value").value(1))
                .andExpect(jsonPath("$.metrics.lateOrderCalendarDays.value").value(2))
                .andExpect(jsonPath("$.metrics.lateOrderElapsedDays.value").value(2.00))
                .andExpect(jsonPath("$.metrics.lateOrderRate.value").value(100.00))
                .andExpect(jsonPath("$.metrics.lateOrderAvgCalendarDays.value").value(2.00))
                .andExpect(jsonPath("$.metrics.lateOrderMaxCalendarDays.value").value(2))
                .andExpect(jsonPath("$.metrics.scrapQty.value").value(1))
                .andExpect(jsonPath("$.metrics.scrapRate.value").value(16.67))
                .andExpect(jsonPath("$.metrics.reportTimelyRate.value").value(50.00))
                .andExpect(jsonPath("$.metrics.outputPerReporter.value").value(2.50));

        mockMvc.perform(get("/api/kpi/details")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(get("/api/kpi/export")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "report"))
                .andExpect(status().isOk());
    }

    @Test
    void lateOrderRateAndAverageAndMaximumLateDaysAcrossThreeAndSixMonthWindows() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String customerCode = "IT-KPI-LATE-" + suffix;
        String lineCode = jdbcTemplate.queryForObject(
                "SELECT code FROM production_line WHERE active = 1 ORDER BY code LIMIT 1",
                String.class);
        long userId = plannerId();
        LocalDateTime dueAt = LocalDateTime.of(2030, 1, 10, 18, 0);

        long onTimeOrder = createOrderForCustomer(suffix + "A", customerCode, lineCode, dueAt);
        long lateTwoDays = createOrderForCustomer(suffix + "B", customerCode, lineCode, dueAt);
        long lateFiveDays = createOrderForCustomer(suffix + "C", customerCode, lineCode, dueAt);
        insertDelivery(onTimeOrder, userId, suffix + "-A",
                LocalDateTime.of(2030, 1, 9, 12, 0));
        insertDelivery(lateTwoDays, userId, suffix + "-B",
                LocalDateTime.of(2030, 1, 12, 18, 0));
        insertDelivery(lateFiveDays, userId, suffix + "-C",
                LocalDateTime.of(2030, 1, 15, 12, 0));

        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", FROM).param("to", TO)
                        .param("customer", customerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.lateOrderCount.value").value(2))
                .andExpect(jsonPath("$.metrics.lateOrderRate.value").value(66.67))
                .andExpect(jsonPath("$.metrics.lateOrderCalendarDays.value").value(7))
                .andExpect(jsonPath("$.metrics.lateOrderAvgCalendarDays.value").value(3.50))
                .andExpect(jsonPath("$.metrics.lateOrderMaxCalendarDays.value").value(5))
                .andExpect(jsonPath("$.metrics.actualOnTimeDeliveryRate.value").value(33.33));

        // A window ending before any receipt exists must report NO_DATA rather than zero.
        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", "2029-07-01").param("to", "2029-12-31")
                        .param("customer", customerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.lateOrderRate.state").value("NO_DATA"))
                .andExpect(jsonPath("$.metrics.lateOrderAvgCalendarDays.state").value("NO_DATA"))
                .andExpect(jsonPath("$.metrics.lateOrderMaxCalendarDays.state").value("NO_DATA"));

        // All receipts fall inside a rolling six-month window ending 2030-01-31.
        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", "2029-08-04").param("to", TO)
                        .param("customer", customerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.lateOrderRate.value").value(66.67));
    }

    private long createOrderForCustomer(String suffix, String customerCode, String lineCode,
                                        LocalDateTime dueAt) {
        DetailView order = orderService.create(new CreateRequest("IT-KPI-CO-" + suffix,
                "IT-KPI-PN-" + suffix, "虚拟 KPI 延期产品", 2, dueAt, null,
                "small", "housing", true, true));
        jdbcTemplate.update(
                "UPDATE sales_order SET customer_code = ?, line_code = ? WHERE id = ?",
                customerCode, lineCode, order.id());
        return order.id();
    }

    @Test
    void selfScopeKeepsOnlyDirectReportsAndDoesNotTurnParticipationIntoOrderWideFacts()
            throws Exception {
        Fixture fixture = createKnownFacts();
        long plannerId = plannerId();
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'SELF', person_code = 'P01' WHERE id = ?",
                plannerId);

        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filters.scopeType").value("SELF"))
                .andExpect(jsonPath("$.filters.orderFactsSupported").value(false))
                .andExpect(jsonPath("$.metrics.actualOnTimeDeliveryRate.state")
                        .value("SCOPE_RESTRICTED"))
                .andExpect(jsonPath("$.metrics.reworkTaskCount.state").value("SCOPE_RESTRICTED"))
                .andExpect(jsonPath("$.metrics.scrapQty.value").value(1))
                .andExpect(jsonPath("$.metrics.reportTimelyRate.value").value(100.00));

        mockMvc.perform(get("/api/kpi/details")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].personCode").value("P01"));

        mockMvc.perform(get("/api/kpi/details")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "delivery"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("KPI_ORDER_FACT_SCOPE_RESTRICTED"));

        mockMvc.perform(get("/api/kpi/trend")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("metric", "delivery"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("KPI_ORDER_FACT_SCOPE_RESTRICTED"));

        mockMvc.perform(get("/api/kpi/export")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "rework"))
                .andExpect(status().isForbidden());
    }

    @Test
    void lineSelfScopeAppliesBothAllowedLineAndOwnPerson() throws Exception {
        Fixture fixture = createKnownFacts();
        long plannerId = plannerId();
        jdbcTemplate.update(
                "UPDATE app_user SET data_scope = 'LINE_SELF', person_code = 'P01' WHERE id = ?",
                plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, ?)",
                plannerId, fixture.lineCode());

        mockMvc.perform(get("/api/kpi/summary")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filters.scopeType").value("LINE_SELF"))
                .andExpect(jsonPath("$.metrics.scrapQty.value").value(1))
                .andExpect(jsonPath("$.metrics.outputPerReporter.value").value(3.00));

        mockMvc.perform(get("/api/kpi/details")
                        .param("from", FROM).param("to", TO)
                        .param("customer", fixture.customerCode())
                        .param("type", "report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].personCode").value("P01"));
    }

    private Fixture createKnownFacts() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DetailView order = orderService.create(new CreateRequest("IT-KPI-" + suffix,
                "IT-KPI-CUST-" + suffix, "虚拟 KPI 产品", 5,
                LocalDateTime.of(2030, 1, 10, 18, 0), null,
                "small", "housing", true, true));
        String customerCode = "IT-KPI-CUSTOMER-" + suffix;
        String lineCode = jdbcTemplate.queryForObject(
                "SELECT code FROM production_line WHERE active = 1 ORDER BY code LIMIT 1",
                String.class);
        jdbcTemplate.update("""
                UPDATE sales_order
                SET customer_code = ?, due_at = ?, line_code = ?
                WHERE id = ?
                """, customerCode, LocalDateTime.of(2030, 1, 10, 18, 0), lineCode, order.id());
        long operationId = jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? ORDER BY seq_no LIMIT 1",
                Long.class, order.id());
        long userId = plannerId();

        insertReport(operationId, userId, "P01", 3, 1,
                LocalDateTime.of(2030, 1, 15, 9, 0),
                LocalDateTime.of(2030, 1, 15, 10, 0));
        insertReport(operationId, userId, "P02", 2, 0,
                LocalDateTime.of(2030, 1, 14, 8, 0),
                LocalDateTime.of(2030, 1, 16, 10, 0));
        insertDelivery(order.id(), userId, suffix + "-ON-TIME",
                LocalDateTime.of(2030, 1, 9, 12, 0));
        insertDelivery(order.id(), userId, suffix + "-LATE",
                LocalDateTime.of(2030, 1, 12, 18, 0));
        return new Fixture(order.id(), customerCode, lineCode);
    }

    private void insertReport(long operationId, long userId, String personCode,
                              int goodQty, int scrapQty, LocalDateTime endedAt,
                              LocalDateTime reportedAt) {
        jdbcTemplate.update("""
                INSERT INTO work_report
                    (order_operation_id, good_qty, scrap_qty, person_code, reporter_user_id,
                     idempotency_key, reported_at, ended_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, operationId, goodQty, scrapQty, personCode, userId,
                "IT-KPI-REPORT-" + UUID.randomUUID(), reportedAt, endedAt);
    }

    private void insertDelivery(long orderId, long userId, String deliveryNo,
                                LocalDateTime receivedAt) {
        jdbcTemplate.update("""
                INSERT INTO delivery_batch
                    (order_id, delivery_no, qty, received_at, receiver, status, created_by)
                VALUES (?, ?, 1, ?, '虚拟签收人', 'RECEIVED', ?)
                """, orderId, deliveryNo, receivedAt, userId);
    }

    private long plannerId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
    }

    private record Fixture(long orderId, String customerCode, String lineCode) {
    }
}
