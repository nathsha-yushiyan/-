package com.machining.aps.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.post;
import static org.assertj.core.api.Assertions.assertThat;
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
class WorkflowIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private OrderService orderService;

    @BeforeEach
    void configurePermissions() {
        long adminId = userId("admin");
        for (String permission : new String[]{
                "urgent:decide", "overtime:approve", "worktime:approve", "due:change"}) {
            jdbcTemplate.update("""
                    INSERT INTO user_permission_override (user_id, permission_code, effect)
                    VALUES (?, ?, 'ALLOW')
                    ON DUPLICATE KEY UPDATE effect = 'ALLOW'
                    """, adminId, permission);
        }
        jdbcTemplate.update("""
                INSERT INTO system_setting (setting_key, setting_value, value_type, category, description)
                VALUES ('workflow.allow_self', 'false', 'BOOLEAN', 'workflow', '虚拟测试')
                ON DUPLICATE KEY UPDATE setting_value = 'false'
                """);
        jdbcTemplate.update(
                "UPDATE system_setting SET setting_value = 'DUE_DATE' "
                        + "WHERE setting_key = 'scheduler.priority_policy'");
    }

    @Test
    void overtimeApprovalCreatesOneCalendarWindowAndForbidsSelfApproval() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO user_permission_override (user_id, permission_code, effect)
                VALUES (?, 'overtime:approve', 'ALLOW')
                ON DUPLICATE KEY UPDATE effect = 'ALLOW'
                """, userId("planner"));
        long requestId = createRequest(overtimeBody());

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WORKFLOW_SELF_APPROVAL_DENIED"));

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("comment", "虚拟批准加班"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedByName").value("系统管理员"))
                .andExpect(jsonPath("$.actions.length()").value(2));

        Map<String, Object> window = jdbcTemplate.queryForMap("""
                SELECT resource_type, resource_code, start_at, end_at, active
                FROM resource_calendar_window WHERE request_id = ?
                """, requestId);
        assertThat(window.get("resource_type")).isEqualTo("ALL");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM resource_calendar_window
                WHERE request_id = ? AND active = 1
                """, Integer.class, requestId)).isEqualTo(1);
        assertThat(window.get("start_at").toString()).startsWith("2035-01-02T18:00");

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFLOW_ALREADY_DECIDED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM resource_calendar_window WHERE request_id = ?",
                Integer.class, requestId)).isEqualTo(1);
    }

    @Test
    void worktimeApprovalRejectsStaleSnapshotAndThenWritesOrderOperation() throws Exception {
        OrderFixture fixture = createOrder();
        Double originalSetup = jdbcTemplate.queryForObject(
                "SELECT setup_minutes FROM order_operation WHERE id = ?",
                Double.class, fixture.operationId());
        Double originalUnit = jdbcTemplate.queryForObject(
                "SELECT unit_minutes FROM order_operation WHERE id = ?",
                Double.class, fixture.operationId());

        Map<String, Object> body = orderRequest("WORKTIME", fixture.orderId());
        body.put("orderOperationId", fixture.operationId());
        body.put("setupMinutes", 45.5);
        body.put("unitMinutes", 12.25);
        long requestId = createRequest(body);

        jdbcTemplate.update("UPDATE order_operation SET setup_minutes = 999 WHERE id = ?",
                fixture.operationId());
        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFLOW_STALE_WORKTIME"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM workflow_request WHERE id = ?", String.class, requestId))
                .isEqualTo("PENDING");

        jdbcTemplate.update("UPDATE order_operation SET setup_minutes = ? WHERE id = ?",
                originalSetup, fixture.operationId());
        // MockMvc joins this test's transaction; clear MyBatis's first-level cache after
        // direct JDBC fixtures changes so the next locked read sees the restored value.
        sqlSessionTemplate.clearCache();
        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.before.setupMinutes").value(originalSetup));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT setup_minutes FROM order_operation WHERE id = ?",
                Double.class, fixture.operationId())).isEqualTo(45.5);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT unit_minutes FROM order_operation WHERE id = ?",
                Double.class, fixture.operationId())).isEqualTo(12.25);
        assertThat(originalUnit).isNotNull();
    }

    @Test
    void dueChangeRequiresExplicitPermissionAndApprovalComputesInternalDue() throws Exception {
        OrderFixture fixture = createOrder();
        jdbcTemplate.update("UPDATE sales_order SET shipping_buffer_minutes = 120 WHERE id = ?",
                fixture.orderId());
        Map<String, Object> body = orderRequest("DUE_CHANGE", fixture.orderId());
        body.put("requestedDueAt", "2035-06-11T18:00:00");
        long requestId = createRequest(body);

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WORKFLOW_DECIDE_DENIED"));

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());

        Timestamp dueAt = jdbcTemplate.queryForObject(
                "SELECT due_at FROM sales_order WHERE id = ?", Timestamp.class, fixture.orderId());
        Timestamp internalDueAt = jdbcTemplate.queryForObject(
                "SELECT internal_due_at FROM sales_order WHERE id = ?",
                Timestamp.class, fixture.orderId());
        assertThat(dueAt.toLocalDateTime()).isEqualTo(LocalDateTime.of(2035, 6, 11, 18, 0));
        assertThat(internalDueAt.toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2035, 6, 11, 16, 0));
    }

    @Test
    void dueChangeRejectsConcurrentShippingBufferChange() throws Exception {
        OrderFixture fixture = createOrder();
        Map<String, Object> body = orderRequest("DUE_CHANGE", fixture.orderId());
        body.put("requestedDueAt", "2035-06-11T18:00:00");
        long requestId = createRequest(body);

        jdbcTemplate.update("UPDATE sales_order SET shipping_buffer_minutes = 60 WHERE id = ?",
                fixture.orderId());
        sqlSessionTemplate.clearCache();

        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFLOW_STALE_ORDER"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT due_at FROM sales_order WHERE id = ?", Timestamp.class, fixture.orderId())
                .toLocalDateTime()).isEqualTo(LocalDateTime.of(2035, 6, 10, 18, 0));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM workflow_request WHERE id = ?", String.class, requestId))
                .isEqualTo("PENDING");
    }

    @Test
    void urgentRejectionHasNoSideEffectAndApprovalDoesNotChangeDefaultDueDatePolicy()
            throws Exception {
        OrderFixture fixture = createOrder();
        long rejectedId = createRequest(orderRequest("URGENT", fixture.orderId()));

        mockMvc.perform(post("/api/workflow/requests/{id}/reject", rejectedId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/workflow/requests/{id}/reject", rejectedId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("comment", "虚拟驳回：先评估影响"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?",
                Integer.class, fixture.orderId())).isZero();

        long approvedId = createRequest(orderRequest("URGENT", fixture.orderId()));
        mockMvc.perform(post("/api/workflow/requests/{id}/approve", approvedId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?",
                Integer.class, fixture.orderId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT setting_value FROM system_setting WHERE setting_key = "
                        + "'scheduler.priority_policy'", String.class)).isEqualTo("DUE_DATE");
    }

    @Test
    void urgentImpactComparesWhatIfScheduleWithoutSavingLevelOrRun() throws Exception {
        OrderFixture fixture = createOrder();
        jdbcTemplate.update("UPDATE system_setting SET setting_value = 'URGENT_APPROVED' "
                + "WHERE setting_key = 'scheduler.priority_policy'");
        Integer runsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_run", Integer.class);

        mockMvc.perform(post("/api/workflow/requests/urgent-impact")
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("orderId", fixture.orderId(), "urgentLevel", 8))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(fixture.orderId()))
                .andExpect(jsonPath("$.beforeUrgentLevel").value(0))
                .andExpect(jsonPath("$.requestedUrgentLevel").value(8))
                .andExpect(jsonPath("$.priorityPolicy").value("URGENT_APPROVED"))
                .andExpect(jsonPath("$.urgentLevelApplied").value(true))
                .andExpect(jsonPath("$.comparison").isMap());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?",
                Integer.class, fixture.orderId())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_run", Integer.class)).isEqualTo(runsBefore);
    }

    @Test
    void lineScopedPlannerCannotSubmitChangeForForeignLine() throws Exception {
        OrderFixture fixture = createOrder();
        long plannerId = userId("planner");
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);

        mockMvc.perform(post("/api/workflow/requests")
                        .contentType(APPLICATION_JSON)
                        .content(json(orderRequest("URGENT", fixture.orderId()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_LINE_SCOPE_DENIED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM workflow_request WHERE entity_id = ?",
                Integer.class, Long.toString(fixture.orderId()))).isZero();
    }

    @Test
    void createOptionsIncludeOperationsAndRespectLineScope() throws Exception {
        OrderFixture fixture = createOrder();
        String productionNo = jdbcTemplate.queryForObject(
                "SELECT production_no FROM sales_order WHERE id = ?", String.class, fixture.orderId());

        mockMvc.perform(get("/api/workflow/requests/options")
                        .param("requestType", "WORKTIME")
                        .param("keyword", productionNo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders[0].id").value(fixture.orderId()))
                .andExpect(jsonPath("$.orders[0].operations[0].id").value(fixture.operationId()));

        long plannerId = userId("planner");
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        sqlSessionTemplate.clearCache();

        mockMvc.perform(get("/api/workflow/requests/options")
                        .param("requestType", "URGENT")
                        .param("keyword", productionNo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders.length()").value(0));

        mockMvc.perform(get("/api/workflow/requests/options")
                        .param("requestType", "OVERTIME"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allResourceAllowed").value(false))
                .andExpect(jsonPath("$.equipment.length()").value(0))
                .andExpect(jsonPath("$.people.length()").value(0))
                .andExpect(jsonPath("$.groups.length()").value(0));
    }

    @Test
    void standaloneApproverCanOpenPageAndDecideButCannotCreateRequests() throws Exception {
        long operatorId = userId("operator");
        jdbcTemplate.update("""
                INSERT INTO user_permission_override (user_id, permission_code, effect)
                VALUES (?, 'urgent:decide', 'ALLOW')
                ON DUPLICATE KEY UPDATE effect = 'ALLOW'
                """, operatorId);

        mockMvc.perform(get("/workflow.html").with(user(principal("operator"))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/workflow/requests").with(user(principal("operator"))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/workflow/requests/options")
                        .with(user(principal("operator")))
                        .param("requestType", "URGENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WORKFLOW_CREATE_DENIED"));
    }

    @Test
    void requesterCanCancelOnlyPendingRequestWithReasonAndNoApprovalEffect() throws Exception {
        OrderFixture fixture = createOrder();
        long requestId = createRequest(orderRequest("URGENT", fixture.orderId()));

        mockMvc.perform(post("/api/workflow/requests/{id}/cancel", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("comment", "虚拟取消"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WORKFLOW_CANCEL_DENIED"));
        mockMvc.perform(post("/api/workflow/requests/{id}/cancel", requestId)
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/workflow/requests/{id}/cancel", requestId)
                        .contentType(APPLICATION_JSON)
                        .content(json(Map.of("comment", "虚拟取消：现场已恢复，不再插单"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.actions[1].action").value("CANCEL"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?",
                Integer.class, fixture.orderId())).isZero();
        mockMvc.perform(post("/api/workflow/requests/{id}/approve", requestId)
                        .with(user(principal("admin")))
                        .contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    void idempotencyKeyReplaysSameRequestButRejectsDifferentContent() throws Exception {
        OrderFixture fixture = createOrder();
        Map<String, Object> body = orderRequest("URGENT", fixture.orderId());
        body.put("requestKey", "IT-WF-IDEM-" + UUID.randomUUID());
        long firstId = createRequest(body);
        long replayId = createRequest(body);
        assertThat(replayId).isEqualTo(firstId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM workflow_request WHERE idempotency_key = ?",
                Integer.class, body.get("requestKey"))).isEqualTo(1);

        body.put("reason", "同一幂等键但修改了申请原因");
        mockMvc.perform(post("/api/workflow/requests")
                        .contentType(APPLICATION_JSON).content(json(body)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFLOW_REQUEST_KEY_CONFLICT"));
    }

    private Map<String, Object> overtimeBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestType", "OVERTIME");
        body.put("reason", "虚拟加班：关键工序赶工");
        body.put("resourceType", "ALL");
        body.put("startAt", "2035-01-02T18:00:00");
        body.put("endAt", "2035-01-02T20:00:00");
        return body;
    }

    private Map<String, Object> orderRequest(String type, long orderId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestType", type);
        body.put("orderId", orderId);
        body.put("reason", "虚拟审批原因");
        if ("URGENT".equals(type)) {
            body.put("urgentLevel", 1);
        }
        return body;
    }

    private long createRequest(Map<String, Object> body) throws Exception {
        String response = mockMvc.perform(post("/api/workflow/requests")
                        .contentType(APPLICATION_JSON).content(json(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private OrderFixture createOrder() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DetailView order = orderService.create(new CreateRequest("IT-WF-" + suffix,
                "IT-WF-CUST-" + suffix, "虚拟流程产品", 5,
                LocalDateTime.of(2035, 6, 10, 18, 0), null,
                "small", "housing", true, true));
        long operationId = jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? ORDER BY seq_no LIMIT 1",
                Long.class, order.id());
        return new OrderFixture(order.id(), operationId);
    }

    private long userId(String username) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = ?", Long.class, username);
    }

    private UserDetails principal(String username) {
        return userDetailsService.loadUserByUsername(username);
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }

    private record OrderFixture(long orderId, long operationId) {
    }
}
