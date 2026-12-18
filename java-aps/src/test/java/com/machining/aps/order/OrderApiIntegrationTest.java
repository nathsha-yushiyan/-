package com.machining.aps.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderDtos.OperationView;
import com.machining.aps.order.OrderDtos.UpdateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class OrderApiIntegrationTest {
    private static final LocalDateTime DUE = LocalDateTime.of(2026, 12, 20, 18, 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void createsOrderWithRouteSnapshotAndFindsItBySameKeywordInListAndCount() throws Exception {
        String suffix = suffix();
        CreateRequest request = request(suffix, "IT-PROD-" + suffix, 10);

        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productionNo").value("IT-PROD-" + suffix))
                .andExpect(jsonPath("$.lineCode").value("flex"))
                .andExpect(jsonPath("$.operations.length()").value(3))
                .andReturn();
        DetailView created = objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), DetailView.class);
        assertThat(created.operations()).extracting(op -> op.seqNo()).containsExactly(1, 2, 3);
        assertThat(created.operations()).allSatisfy(op -> {
            assertThat(op.plannedQty()).isEqualTo(10);
            assertThat(op.completedQty()).isZero();
        });

        mockMvc.perform(get("/api/orders")
                        .param("keyword", "IT-PROD-" + suffix)
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(created.id()))
                .andExpect(jsonPath("$.items[0].operationCount").value(3))
                .andExpect(jsonPath("$.items[0].completedQty").value(0));
    }

    @Test
    void copiesRouteDesignatedEquipmentIntoOrderSnapshotAndKeepsItDuringDeliveryUpdate() throws Exception {
        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = 'M01' "
                + "WHERE route_code = 'housing' AND seq_no = 1");
        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = NULL "
                + "WHERE route_code = 'housing' AND seq_no = 2");

        MvcResult formResult = mockMvc.perform(get("/api/master/order-form").param("lineCode", "flex"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode form = objectMapper.readTree(formResult.getResponse().getContentAsByteArray());
        JsonNode operations = null;
        for (JsonNode route : form.path("routes")) {
            if ("housing".equals(route.path("code").asText())) {
                operations = route.path("operations");
                break;
            }
        }
        assertThat(operations).isNotNull();
        assertThat(operations.get(0).path("designatedEquipmentCode").asText()).isEqualTo("M01");
        assertThat(operations.get(1).path("designatedEquipmentCode").isNull()).isTrue();

        String suffix = suffix();
        CreateRequest request = request(suffix, "IT-EQ-" + suffix, 10);
        DetailView created = create(request);
        assertThat(created.operations())
                .extracting(OperationView::designatedEquipmentCode)
                .containsExactly("M01", null, null);
        assertThat(jdbcTemplate.queryForList("""
                SELECT designated_equipment_code
                FROM order_operation
                WHERE order_id = ?
                ORDER BY seq_no
                """, String.class, created.id())).containsExactly("M01", null, null);

        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = 'M02' "
                + "WHERE route_code = 'housing' AND seq_no = 1");
        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(10, DUE, created.version()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code
                FROM order_operation
                WHERE order_id = ? AND seq_no = 1
                """, String.class, created.id())).isEqualTo("M01");
    }

    @Test
    void plannerCanTemporarilyDesignateEquipmentForOrderOperationAndClearIt() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-DM-" + suffix, 8));

        // 已开工 → 冲突（放在首次 selectOperations 之前，避免测试事务内 MyBatis 一级缓存读到旧行）
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 3 WHERE order_id = ? AND seq_no = 1",
                created.id());
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 1)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M01"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPERATION_STARTED"));
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 0 WHERE order_id = ? AND seq_no = 1",
                created.id());

        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode").value("M02"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code FROM order_operation
                WHERE order_id = ? AND seq_no = 2
                """, String.class, created.id())).isEqualTo("M02");

        // 未知机台 → 400
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("NO-SUCH"))))
                .andExpect(status().isBadRequest());

        // 空串 = 取消指定
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()));

        // 工序不存在
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 99)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isBadRequest());
    }

    @Autowired
    private OrderService orderService;

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotDesignateEquipment() throws Exception {
        String suffix = suffix();
        // 直接走服务层建单（绕过 controller 的 order:edit），再验证 operator 无 schedule:edit。
        DetailView created = orderService.create(request(suffix, "IT-DMO-" + suffix, 8));
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 1)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M01"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void generatesDistinctProductionNumbersWhenLeftBlank() throws Exception {
        String suffix = suffix();
        DetailView first = create(request(suffix + "A", " ", 6));
        DetailView second = create(request(suffix + "B", null, 7));

        assertThat(first.productionNo()).startsWith("YM-DEMO-");
        assertThat(second.productionNo()).startsWith("YM-DEMO-");
        assertThat(first.productionNo()).isNotEqualTo(second.productionNo());
    }

    @Test
    void rejectsStaleVersion() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-PROD-" + suffix, 20));
        UpdateRequest update = new UpdateRequest(20, DUE.plusDays(1), 0);

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void rejectsQuantityBelowReportedProgress() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-QTY-" + suffix, 20));
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 8 WHERE order_id = ?",
                created.id());

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(5, DUE, 0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QTY_BEFORE_REPORTED"));
    }

    @Test
    void validatesQuantityAndExposesOrderFormMasterData() throws Exception {
        CreateRequest invalid = request(suffix(), "IT-INVALID", 0);
        mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.qty").exists());

        mockMvc.perform(get("/api/master/order-form").param("lineCode", "flex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.routes.length()").value(5))
                .andExpect(jsonPath("$.routes[0].operations.length()").isNumber());

        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment.length()").value(12))
                .andExpect(jsonPath("$.people.length()").value(8));
    }

    private DetailView create(CreateRequest request) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), DetailView.class);
    }

    private static CreateRequest request(String suffix, String productionNo, int qty) {
        return new CreateRequest("IT-CUST-" + suffix, productionNo, "虚拟测试产品",
                qty, DUE, null, "small", "housing", true, true);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
