package com.machining.aps.quality;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.machining.aps.support.TestRequests.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #61：检验记录 REWORK 处置只生成 SUGGESTED 返工建议，计划员确认后才占用产能。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class ReworkSuggestionIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDetailsService appUserDetailsService;

    @Test
    void reworkDispositionCreatesSuggestionWithoutCapacityThenPlannerConfirms() throws Exception {
        LotOperation target = firstLotOperation();
        int originalReworkQty = target.reworkQty();
        long inspectionId = createFailingInspection(target);

        mockMvc.perform(post("/api/quality/inspections/{id}/disposition", inspectionId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("disposition", "REWORK"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disposition").value("REWORK"));

        // 处置瞬间不应增加 rework_qty（不占产能）
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty);
        long suggestionId = jdbcTemplate.queryForObject(
                "SELECT id FROM rework_task WHERE quality_inspection_id = ? AND status = 'SUGGESTED'",
                Long.class, inspectionId);
        assertThat(countActiveForInspection(inspectionId)).isEqualTo(1);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/rework/suggestions").param("limit", "300"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + suggestionId + ")].status")
                        .value(org.hamcrest.Matchers.hasItem("SUGGESTED")))
                .andExpect(jsonPath("$[?(@.id == " + suggestionId + ")].schedulingStatus")
                        .value(org.hamcrest.Matchers.hasItem("PENDING_PLANNER_CONFIRMATION")))
                .andExpect(jsonPath("$[?(@.id == " + suggestionId + ")].capacityTaskCreated")
                        .value(org.hamcrest.Matchers.hasItem(false)));

        // 检验员（无 rework:manage / schedule:edit）无权通过状态接口处理建议
        mockMvc.perform(post("/api/rework/{id}/status", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("inspector")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("status", "CANCELLED", "expectedStatus", "SUGGESTED"))))
                .andExpect(status().isForbidden());

        // 操作员无 schedule:edit，不能确认
        mockMvc.perform(post("/api/rework/{id}/confirm", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("operator"))))
                .andExpect(status().isForbidden());

        // 建议未决时，手工登记同一检验的返工被拒绝
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("orderId", target.orderId());
        manual.put("lotId", target.lotId());
        manual.put("orderOperationId", target.operationId());
        manual.put("lotOperationId", target.id());
        manual.put("qualityInspectionId", inspectionId);
        manual.put("requestId", "IT-REWORK-SUGG-" + java.util.UUID.randomUUID());
        manual.put("reason", "处置后手工重复登记");
        manual.put("qty", 1);
        manual.put("qualityLoss", 0);
        mockMvc.perform(post("/api/rework")
                        .contentType(APPLICATION_JSON).content(json(manual)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_SUGGESTION_EXISTS"));
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty);

        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);

        // 计划员确认（空 body 采用建议默认值）→ OPEN，追加 rework_qty
        mockMvc.perform(post("/api/rework/{id}/confirm", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("planner"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.qty").value(target.plannedQty()))
                .andExpect(jsonPath("$.confirmedBy").value((int) plannerId))
                .andExpect(jsonPath("$.confirmedAt").isNotEmpty())
                .andExpect(jsonPath("$.schedulingStatus").value("DEMAND_INCLUDED"))
                .andExpect(jsonPath("$.capacityTaskCreated").value(true));
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty + target.plannedQty());

        // 重复确认被拒
        mockMvc.perform(post("/api/rework/{id}/confirm", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("planner")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("expectedStatus", "SUGGESTED"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_STATUS_CHANGED"));
    }

    @Test
    void plannerRejectCancelsSuggestionWithoutChangingReworkQty() throws Exception {
        LotOperation target = firstLotOperation();
        int originalReworkQty = target.reworkQty();
        long inspectionId = createFailingInspection(target);

        mockMvc.perform(post("/api/quality/inspections/{id}/disposition", inspectionId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("disposition", "REWORK"))))
                .andExpect(status().isOk());

        long suggestionId = jdbcTemplate.queryForObject(
                "SELECT id FROM rework_task WHERE quality_inspection_id = ? AND status = 'SUGGESTED'",
                Long.class, inspectionId);

        // 操作员不能驳回
        mockMvc.perform(post("/api/rework/{id}/reject", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("operator")))
                        .param("expectedStatus", "SUGGESTED"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/rework/{id}/reject", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("planner")))
                        .param("expectedStatus", "SUGGESTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.schedulingStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.closedAt").isNotEmpty());

        // 驳回不回冲任何 rework_qty（建议本就未占用产能）
        assertThat(reworkQty(target.id())).isEqualTo(originalReworkQty);

        // 驳回后不能再确认
        mockMvc.perform(post("/api/rework/{id}/confirm", suggestionId)
                        .with(user(appUserDetailsService.loadUserByUsername("planner"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWORK_ALREADY_DECIDED"));
    }

    private long createFailingInspection(LotOperation target) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", target.orderId());
        body.put("lotId", target.lotId());
        body.put("orderOperationId", target.operationId());
        body.put("inspectionType", "FINAL");
        body.put("result", "FAIL");
        body.put("defectReason", "尺寸超差");
        String response = mockMvc.perform(post("/api/quality/inspections")
                        .contentType(APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.result").value("FAIL"))
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(response);
        return node.get("id").asLong();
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

    private int countActiveForInspection(long inspectionId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rework_task WHERE quality_inspection_id = ? AND status <> 'CANCELLED'",
                Integer.class, inspectionId);
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }

    private record LotOperation(long orderId, long lotId, long operationId, long id,
                                int plannedQty, int reworkQty) {
    }
}
