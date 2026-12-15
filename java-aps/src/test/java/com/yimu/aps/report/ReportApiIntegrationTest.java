package com.yimu.aps.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yimu.aps.order.OrderDtos.CreateRequest;
import com.yimu.aps.order.OrderDtos.DetailView;
import com.yimu.aps.order.OrderService;
import com.yimu.aps.report.ReportDtos.SubmitRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static com.yimu.aps.support.TestRequests.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ReportApiIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderService orderService;

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorPersonIsForcedAndDuplicateIdempotencyKeyDoesNotIncreaseProgress() throws Exception {
        DetailView order = createOrder(5);
        long operationId = operationId(order.id(), 1);
        String key = UUID.randomUUID().toString();
        SubmitRequest request = request(operationId, 2, 1, "M03", "P02", key);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.report.personCode").value("P01"))
                .andExpect(jsonPath("$.report.reporterName").value("操作员 A"));

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.report.personCode").value("P01"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT scrap_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'WORK_REPORTED' AND entity_id = (
                    SELECT CAST(id AS CHAR) FROM work_report WHERE order_operation_id = ?
                ) COLLATE utf8mb4_unicode_ci AND actor_user_id IS NOT NULL
                """, Integer.class, operationId)).isEqualTo(1);

        mockMvc.perform(get("/api/reports").param("orderId", String.valueOf(order.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(order.id()))
                .andExpect(jsonPath("$[0].operationId").value(operationId))
                .andExpect(jsonPath("$[0].goodQty").value(2))
                .andExpect(jsonPath("$[0].scrapQty").value(1))
                .andExpect(jsonPath("$[0].personCode").value("P01"))
                .andExpect(jsonPath("$[0].reporterName").value("操作员 A"));

        mockMvc.perform(get("/api/reports/operations")
                        .param("orderId", String.valueOf(order.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].completedQty").value(2));
    }

    @Test
    void rejectsGoodQuantityAboveRemainingWithoutWritingReport() throws Exception {
        DetailView order = createOrder(3);
        long operationId = operationId(order.id(), 1);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 4, 0, "M03", "P01", UUID.randomUUID().toString()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_QTY_EXCEEDED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId)).isZero();
    }

    @Test
    void rejectsReusingIdempotencyKeyWithDifferentQuantities() throws Exception {
        DetailView order = createOrder(6);
        long operationId = operationId(order.id(), 1);
        String key = UUID.randomUUID().toString();

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 1, 0, "M03", "P01", key))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 2, 0, "M03", "P01", key))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSE"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId))
                .isEqualTo(1);
    }

    @Test
    void lastOperationCompletionSetsOrderCompletedAndDoesNotSumOperationQuantities() throws Exception {
        DetailView order = createOrder(3);
        for (int seq = 1; seq <= 3; seq++) {
            long operationId = operationId(order.id(), seq);
            String equipment = seq == 3 ? "QC1" : seq == 2 ? "M01" : "M03";
            String person = seq == 3 ? "P07" : "P01";
            mockMvc.perform(post("/api/reports")
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(request(
                                    operationId, 3, 0, equipment, person, UUID.randomUUID().toString()))))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/orders/{id}", order.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedQty").value(3))
                .andExpect(jsonPath("$.operations[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.operations[2].status").value("COMPLETED"));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotWriteOrdersOrReadAudit() throws Exception {
        CreateRequest orderRequest = new CreateRequest("IT-AUTH-" + UUID.randomUUID().toString().substring(0, 8),
                "IT-AUTH-PROD-" + UUID.randomUUID().toString().substring(0, 8), "虚拟权限产品",
                1, LocalDateTime.of(2026, 12, 20, 18, 0), null,
                "small", "housing", true, true);

        mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(orderRequest)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/audit"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithAnonymousUser
    void anonymousApiRequestGetsJsonUnauthorized() throws Exception {
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private DetailView createOrder(int qty) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return orderService.create(new CreateRequest("IT-REPORT-" + suffix,
                "IT-RP-" + suffix, "虚拟报工产品", qty,
                LocalDateTime.of(2026, 12, 20, 18, 0), null,
                "small", "housing", true, true));
    }

    private long operationId(long orderId, int seqNo) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = ?",
                Long.class, orderId, seqNo);
    }

    private static SubmitRequest request(long operationId, int goodQty, int scrapQty,
                                         String equipmentCode, String personCode, String key) {
        return new SubmitRequest(operationId, goodQty, scrapQty, null,
                equipmentCode, personCode, key);
    }
}
