package com.machining.aps.outsourcing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class OutsourcingIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void acceptedOutsourcingWritesBatchAndOrderProgressOnlyOnce() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);

        send(outsourcingId, 1, "2035-01-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-01-03T08:00:00");
        passReturnInspection(outsourcingId, "2035-01-03T12:00:00");

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(2, "2035-01-04T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_ACCEPT_QTY_MISMATCH"));
        assertProgress(target, 0, 0);

        accept(outsourcingId, 1, "2035-01-04T08:00:00");
        assertProgress(target, 1, 1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM lot_operation WHERE id = ?", String.class,
                target.lotOperationId())).isIn("IN_PROGRESS", "COMPLETED");

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-01-05T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_STATUS_INVALID"));
        assertProgress(target, 1, 1);
    }

    @Test
    void partiallyReturnedOutsourcingCanContinueSendingRemainingQty() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 2);

        send(outsourcingId, 1, "2035-03-01T08:00:00");
        mockMvc.perform(post("/api/outsourcing/orders/{id}/return", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-03-03T08:00:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIALLY_RETURNED"));

        mockMvc.perform(post("/api/outsourcing/orders/{id}/send", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-03-04T08:00:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIALLY_RETURNED"))
                .andExpect(jsonPath("$.sentQty").value(2));

        doReturn(outsourcingId, 1, "2035-03-06T08:00:00");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(qty), 0) FROM outsourcing_event
                WHERE outsourcing_order_id = ? AND event_type = 'RETURNED'
                """, Integer.class, outsourcingId)).isEqualTo(2);
    }

    @Test
    void outsourcingOperationIsExcludedFromInternalReporting() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("operationId", target.operationId());
        report.put("lotId", target.lotId());
        report.put("goodQty", 1);
        report.put("scrapQty", 0);
        report.put("personCode", "VIRTUAL-PERSON");
        report.put("equipmentCode", "VIRTUAL-EQUIPMENT");
        report.put("idempotencyKey", "IT-OUTSOURCING-REPORT-" + UUID.randomUUID());
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON).content(json(report)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_OPERATION"));

        String response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/reports/operations")
                        .param("orderId", Long.toString(target.orderId()))
                        .param("includeCompleted", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode operations = objectMapper.readTree(response);
        for (JsonNode operation : operations) {
            assertThat(operation.get("id").asLong()).isNotEqualTo(target.operationId());
        }
    }

    @Test
    void acceptanceFailsClosedWhenInternalProgressAlreadyConsumedRemainingQty() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-02-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-02-03T08:00:00");
        passReturnInspection(outsourcingId, "2035-02-03T12:00:00");

        jdbcTemplate.update("UPDATE lot_operation SET completed_qty = planned_qty WHERE id = ?",
                target.lotOperationId());
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = planned_qty WHERE id = ?",
                target.operationId());

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-02-04T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_PROGRESS_EXCEEDED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM lot_operation WHERE id = ?", Integer.class,
                target.lotOperationId())).isEqualTo(target.plannedQty());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class,
                target.operationId())).isEqualTo(target.plannedQty());
    }

    @Test
    void acceptBlockedWithoutPassedReturnInspection() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-04-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-04-03T08:00:00");

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-04-04T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_RETURN_INSPECTION_REQUIRED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM outsourcing_order WHERE id = ?", String.class, outsourcingId))
                .isEqualTo("RETURNED");
    }

    @Test
    void acceptBlockedWhenReturnInspectionResultIsFail() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-05-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-05-03T08:00:00");
        returnInspection(outsourcingId, "FAIL", "SCRAP", "2035-05-03T12:00:00");

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-05-04T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_RETURN_INSPECTION_REQUIRED"));
    }

    @Test
    void conditionalPassWithoutConcessionStillBlocked() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-06-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-06-03T08:00:00");
        returnInspection(outsourcingId, "CONDITIONAL_PASS", "HOLD", "2035-06-03T12:00:00");

        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", outsourcingId)
                        .contentType(APPLICATION_JSON)
                        .content(json(event(1, "2035-06-04T08:00:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTSOURCING_RETURN_INSPECTION_REQUIRED"));
    }

    @Test
    void conditionalPassWithConcessionAllowed() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-07-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-07-03T08:00:00");
        returnInspection(outsourcingId, "CONDITIONAL_PASS", "CONCESSION", "2035-07-03T12:00:00");

        accept(outsourcingId, 1, "2035-07-04T08:00:00");
        assertProgress(target, 1, 1);
    }

    @Test
    void returnGateCanBeDisabledBySetting() throws Exception {
        Target target = selectOpenOperation();
        markOutsourcing(target);
        long outsourcingId = createOutsourcing(target, 1);
        send(outsourcingId, 1, "2035-08-01T08:00:00");
        doReturn(outsourcingId, 1, "2035-08-03T08:00:00");

        jdbcTemplate.update(
                "UPDATE system_setting SET setting_value = 'false' WHERE setting_key = ?",
                "quality.outsourcing_return_gate");
        accept(outsourcingId, 1, "2035-08-04T08:00:00");
        assertProgress(target, 1, 1);
    }

    private long createOutsourcing(Target target, int qty) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", target.orderId());
        body.put("lotId", target.lotId());
        body.put("orderOperationId", target.operationId());
        body.put("vendorName", "虚拟外协厂商");
        body.put("outsourcingNo", "IT-OUT-" + UUID.randomUUID());
        body.put("qty", qty);
        String response = mockMvc.perform(post("/api/outsourcing/orders")
                        .contentType(APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private void send(long id, int qty, String at) throws Exception {
        mockMvc.perform(post("/api/outsourcing/orders/{id}/send", id)
                        .contentType(APPLICATION_JSON).content(json(event(qty, at))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));
    }

    private void doReturn(long id, int qty, String at) throws Exception {
        mockMvc.perform(post("/api/outsourcing/orders/{id}/return", id)
                        .contentType(APPLICATION_JSON).content(json(event(qty, at))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"));
    }

    private void passReturnInspection(long id, String at) throws Exception {
        returnInspection(id, "PASS", "RELEASE", at);
    }

    private void returnInspection(long id, String result, String disposition, String at) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("inspectionType", "OUTSOURCING_RETURN");
        body.put("result", result);
        body.put("disposition", disposition);
        body.put("inspectedAt", at);
        body.put("note", "虚拟回厂复检");
        mockMvc.perform(post("/api/outsourcing/orders/{id}/return-inspection", id)
                        .contentType(APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.result").value(result));
    }

    private void accept(long id, int qty, String at) throws Exception {
        mockMvc.perform(post("/api/outsourcing/orders/{id}/accept", id)
                        .contentType(APPLICATION_JSON).content(json(event(qty, at))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    private Map<String, Object> event(int qty, String at) {
        return Map.of("qty", qty, "eventAt", at, "note", "虚拟集成测试");
    }

    private void markOutsourcing(Target target) {
        jdbcTemplate.update("UPDATE order_operation SET execution_mode = 'OUTSOURCING' WHERE id = ?",
                target.operationId());
    }

    private void assertProgress(Target target, int lotCompleted, int operationCompleted) {
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM lot_operation WHERE id = ?", Integer.class,
                target.lotOperationId())).isEqualTo(lotCompleted);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class,
                target.operationId())).isEqualTo(operationCompleted);
    }

    private Target selectOpenOperation() {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT o.id AS order_id, l.id AS lot_id, oo.id AS operation_id,
                       lo.id AS lot_operation_id, lo.planned_qty
                FROM sales_order o
                JOIN order_operation oo ON oo.order_id = o.id
                JOIN lot_operation lo ON lo.order_operation_id = oo.id
                JOIN production_lot l ON l.id = lo.lot_id
                WHERE o.status IN ('PLANNED', 'IN_PROGRESS')
                  AND oo.completed_qty = 0
                  AND lo.completed_qty = 0
                  AND lo.planned_qty >= 2
                ORDER BY o.id, oo.seq_no, l.id
                LIMIT 1
                """);
        return new Target(
                ((Number) row.get("order_id")).longValue(),
                ((Number) row.get("lot_id")).longValue(),
                ((Number) row.get("operation_id")).longValue(),
                ((Number) row.get("lot_operation_id")).longValue(),
                ((Number) row.get("planned_qty")).intValue());
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }

    private record Target(long orderId, long lotId, long operationId,
                          long lotOperationId, int plannedQty) {
    }
}
