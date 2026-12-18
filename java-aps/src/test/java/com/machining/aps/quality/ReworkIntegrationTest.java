package com.machining.aps.quality;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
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
class ReworkIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void requestKeyReplayDoesNotDuplicateAndCancellationReversesReworkQty() throws Exception {
        LotOperation target = firstLotOperation();
        int originalReworkQty = target.reworkQty();
        String requestKey = "IT-REWORK-" + UUID.randomUUID();
        Map<String, Object> request = request(target, null, requestKey, 1, "虚拟尺寸返工");

        long reworkId = createRework(request);
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty + 1);
        assertThat(countRequestKey(requestKey)).isEqualTo(1);

        mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON).content(json(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(reworkId));
        assertThat(countRequestKey(requestKey)).isEqualTo(1);
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty + 1);

        Map<String, Object> changed = new LinkedHashMap<>(request);
        changed.put("reason", "同一请求号但原因不同");
        mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON).content(json(changed)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_REQUEST_KEY_CONFLICT"));

        mockMvc.perform(post("/api/rework/{id}/status", reworkId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("status", "CANCELLED", "expectedStatus", "OPEN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.closedAt").isNotEmpty());
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty);

        mockMvc.perform(post("/api/rework/{id}/status", reworkId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("status", "CANCELLED", "expectedStatus", "OPEN"))))
                .andExpect(status().isConflict());
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty);

        Map<String, Object> excessive = request(target, null,
                "IT-REWORK-" + UUID.randomUUID(), target.plannedQty() + 1, "超出计划数量");
        mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON).content(json(excessive)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_QTY_EXCEEDED"));
    }

    @Test
    void sourceReportCannotBeOverSubscribedAndCancelledReworkFreesQuantity() throws Exception {
        LotOperation target = firstLotOperation();
        long reportId = insertSingleGoodReport(target);
        String firstKey = "IT-REWORK-" + UUID.randomUUID();
        long reworkId = createRework(request(target, reportId, firstKey, 1, "虚拟原报工返工"));

        mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON)
                        .content(json(request(target, reportId,
                                "IT-REWORK-" + UUID.randomUUID(), 1, "重复占用同一报工"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_QTY_EXCEEDED"));

        mockMvc.perform(post("/api/rework/{id}/status", reworkId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("status", "CANCELLED", "expectedStatus", "OPEN"))))
                .andExpect(status().isOk());

        createRework(request(target, reportId,
                "IT-REWORK-" + UUID.randomUUID(), 1, "取消后重新登记"));
    }

    private long createRework(Map<String, Object> request) throws Exception {
        String response = mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON).content(json(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.qty").value(1))
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(response);
        return node.get("id").asLong();
    }

    private Map<String, Object> request(LotOperation target, Long reportId,
                                        String requestKey, int qty, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", target.orderId());
        body.put("lotId", target.lotId());
        body.put("orderOperationId", target.operationId());
        body.put("lotOperationId", target.id());
        body.put("sourceReportId", reportId);
        body.put("requestId", requestKey);
        body.put("reason", reason);
        body.put("qty", qty);
        body.put("qualityLoss", 0);
        return body;
    }

    private long insertSingleGoodReport(LotOperation target) {
        KeyHolder keys = new GeneratedKeyHolder();
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO work_report
                        (order_operation_id, lot_id, lot_operation_id, good_qty, scrap_qty,
                         reporter_user_id, idempotency_key, reported_at)
                    VALUES (?, ?, ?, 1, 0, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, target.operationId());
            statement.setLong(2, target.lotId());
            statement.setLong(3, target.id());
            statement.setLong(4, adminId);
            statement.setString(5, "IT-REPORT-" + UUID.randomUUID());
            statement.setObject(6, LocalDateTime.of(2026, 12, 14, 9, 0));
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    private LotOperation firstLotOperation() {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT o.id AS order_id, l.id AS lot_id, oo.id AS operation_id,
                       lo.id AS lot_operation_id, lo.planned_qty, lo.rework_qty
                FROM sales_order o
                JOIN order_operation oo ON oo.order_id = o.id
                JOIN lot_operation lo ON lo.order_operation_id = oo.id
                JOIN production_lot l ON l.id = lo.lot_id
                WHERE lo.planned_qty >= 1
                ORDER BY o.id, oo.seq_no, l.id
                LIMIT 1
                """);
        return new LotOperation(
                ((Number) row.get("order_id")).longValue(),
                ((Number) row.get("lot_id")).longValue(),
                ((Number) row.get("operation_id")).longValue(),
                ((Number) row.get("lot_operation_id")).longValue(),
                ((Number) row.get("planned_qty")).intValue(),
                ((Number) row.get("rework_qty")).intValue());
    }

    private int reworkQty(long lotOperationId) {
        return jdbcTemplate.queryForObject(
                "SELECT rework_qty FROM lot_operation WHERE id = ?", Integer.class, lotOperationId);
    }

    private int countRequestKey(String requestKey) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rework_task WHERE request_key = ?", Integer.class, requestKey);
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }

    private record LotOperation(long orderId, long lotId, long operationId, long id,
                                int plannedQty, int reworkQty) {
    }
}
