package com.machining.aps.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Map;

import static com.machining.aps.support.TestRequests.post;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class PlanWorkflowIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDetailsService userDetailsService;

    @BeforeEach
    void enableApproval() {
        jdbcTemplate.update("UPDATE system_setting SET setting_value = 'true' WHERE setting_key = 'approval.enabled'");
        jdbcTemplate.update("UPDATE system_setting SET setting_value = 'true' WHERE setting_key = 'approval.sign_required'");
        jdbcTemplate.update("UPDATE system_setting SET setting_value = 'false' WHERE setting_key = 'approval.allow_self'");
        jdbcTemplate.update("UPDATE system_setting SET setting_value = 'true' WHERE setting_key = 'approval.admin_fallback'");
    }

    @Test
    void submitApproveSignAndPublishEnforceSelfApprovalAndCompletion() throws Exception {
        clearDedicatedApprovalGrants();
        long runId = createRun();

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_APPROVAL_INCOMPLETE"));
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/submit", runId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.approvals[0].requestedByName").isNotEmpty());

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/approve", runId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_SELF_APPROVAL_DENIED"));

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/approve", runId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content(json(Map.of("comment", "虚拟批准"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("PENDING_SIGN"))
                .andExpect(jsonPath("$.approvals[1].actedByName").isNotEmpty())
                .andExpect(jsonPath("$.pendingLineCodes.length()").value(1))
                .andExpect(jsonPath("$.pendingLineCodes[0]").value(nullValue()));

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/sign", runId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("lineCode", ""))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_SELF_APPROVAL_DENIED"));
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/sign", runId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content(json(Map.of("lineCode", ""))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("READY_TO_PUBLISH"));

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId)
                        .with(user(principal("admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("PUBLISHED"));
        org.assertj.core.api.Assertions.assertThat(jdbcTemplate.queryForObject(
                "SELECT flow_status FROM schedule_run WHERE id = ?", String.class, runId))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void rejectionRequiresReasonAndAllowsExplicitResubmission() throws Exception {
        clearDedicatedApprovalGrants();
        long runId = createRun();
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/submit", runId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/reject", runId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/reject", runId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("comment", "虚拟驳回：请调整顺序"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("REJECTED"));
        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_APPROVAL_INCOMPLETE"));

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/submit", runId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("PENDING_APPROVAL"));
        org.assertj.core.api.Assertions.assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM plan_approval WHERE run_id = ? AND node = 'SUBMIT'",
                Integer.class, runId)).isEqualTo(2);
    }

    @Test
    void lineScopedApprovalAndSignatureAreEnforcedForCustomPositions() throws Exception {
        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-WF-A', '虚拟流程 A 线', 'A', '#aaa', 1)");
        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-WF-B', '虚拟流程 B 线', 'B', '#bbb', 1)");
        long runId = createRunWithOneTaskOnLine();

        long limitedVpId = createUser("it_vp_limited", "PRODUCTION_VP", "LINE");
        jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, 'IT-WF-B')", limitedVpId);
        long vpId = createUser("it_vp_allowed", "PRODUCTION_VP", "LINE");
        jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, 'IT-WF-A')", vpId);
        long supervisorId = createUser("it_supervisor", "WORKSHOP_SUPERVISOR", "LINE");
        jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, 'IT-WF-A')", supervisorId);

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/submit", runId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/approve", runId)
                        .with(user(principal("it_vp_limited")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_LINE_SCOPE_DENIED"));

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/approve", runId)
                        .with(user(principal("it_vp_allowed")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("PENDING_SIGN"))
                .andExpect(jsonPath("$.pendingLineCodes[0]").value("IT-WF-A"));

        mockMvc.perform(post("/api/workflow/plans/runs/{id}/sign", runId)
                        .with(user(principal("it_supervisor")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("lineCode", "IT-WF-B"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_LINE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/workflow/plans/runs/{id}/sign", runId)
                        .with(user(principal("it_supervisor")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("lineCode", "IT-WF-A"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.flowStatus").value("READY_TO_PUBLISH"));

        mockMvc.perform(get("/api/workflow/plans/runs/{id}", runId)
                        .with(user(principal("it_supervisor"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(runId));
    }

    @Test
    void planFlowQueriesRequirePlanOrPublishPermissionEvenWithAllDataScope() throws Exception {
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'ALL' WHERE username = 'operator'");

        mockMvc.perform(get("/api/workflow/plans")
                        .with(user(principal("operator"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/workflow/plans/runs/{id}", 1)
                        .with(user(principal("operator"))))
                .andExpect(status().isForbidden());
    }

    /**
     * 本用例验证“系统内没有专职审批/签收人时，具备发布权的管理员兜底”的场景。
     * 测试配置会播种演示岗位账号（vp 持有 plan:approve、supervisor 持有 plan:sign），
     * 使兜底条件不再成立；事务内临时移除这些岗位授权，用例结束自动回滚。
     */
    private void clearDedicatedApprovalGrants() {
        jdbcTemplate.update("""
                DELETE up FROM user_position up
                JOIN position_permission pp ON pp.position_code = up.position_code
                WHERE pp.permission_code IN ('plan:approve', 'plan:sign')
                """);
    }

    private long createRun() {
        Long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO schedule_run (trigger_type, status, created_by)
                    VALUES ('MANUAL', 'DRAFT', ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, plannerId);
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    private long createRunWithOneTaskOnLine() {
        long runId = createRun();
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT o.id AS order_id, oo.id AS operation_id, l.id AS lot_id
                FROM sales_order o
                JOIN order_operation oo ON oo.order_id = o.id
                JOIN production_lot l ON l.order_id = o.id
                ORDER BY o.id, oo.seq_no, l.id
                LIMIT 1
                """);
        long orderId = ((Number) row.get("order_id")).longValue();
        long operationId = ((Number) row.get("operation_id")).longValue();
        long lotId = ((Number) row.get("lot_id")).longValue();
        jdbcTemplate.update("UPDATE sales_order SET line_code = 'IT-WF-A' WHERE id = ?", orderId);
        jdbcTemplate.update("""
                INSERT INTO schedule_task
                    (run_id, order_id, order_operation_id, lot_id, order_qty, allocated_qty)
                VALUES (?, ?, ?, ?, 1, 1)
                """, runId, orderId, operationId, lotId);
        return runId;
    }

    private long createUser(String username, String position, String dataScope) {
        jdbcTemplate.update("""
                INSERT INTO app_user (username, password_hash, display_name, role, data_scope, active)
                VALUES (?, 'NOT_USED_BY_MOCK_LOGIN', ?, 'OPERATOR', ?, 1)
                """, username, username, dataScope);
        Long id = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?",
                Long.class, username);
        jdbcTemplate.update("INSERT INTO user_position (user_id, position_code) VALUES (?, ?)",
                id, position);
        return id;
    }

    private UserDetails principal(String username) {
        return userDetailsService.loadUserByUsername(username);
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }
}
