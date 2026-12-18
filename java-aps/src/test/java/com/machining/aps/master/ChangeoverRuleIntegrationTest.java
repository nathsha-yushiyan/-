package com.machining.aps.master;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #59：换型矩阵 changeover_rule 的维护接口（计划员可维护，操作员不可）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ChangeoverRuleIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void plannerCanCreateListEditAndDeactivateRules() throws Exception {
        long id = createRule("IT-FAM-A", "IT-FAM-B", 45, true);

        mockMvc.perform(get("/api/master/changeover-rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].changeoverMinutes")
                        .value(org.hamcrest.Matchers.hasItem(45)))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].active")
                        .value(org.hamcrest.Matchers.hasItem(true)));

        // 修改分钟数并停用。
        mockMvc.perform(put("/api/master/changeover-rules/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-A", "IT-FAM-B", 60, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changeoverMinutes").value(60))
                .andExpect(jsonPath("$.active").value(false));

        // 默认只列启用规则；停用后须 includeInactive=true 才可见（该参数也要 master:edit）。
        mockMvc.perform(get("/api/master/changeover-rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")]").isEmpty());
        mockMvc.perform(get("/api/master/changeover-rules").param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].changeoverMinutes")
                        .value(org.hamcrest.Matchers.hasItem(60)));
    }

    @Test
    void duplicateFamilyPairSameFamilyAndInvalidMinutesAreRejected() throws Exception {
        createRule("IT-FAM-C", "IT-FAM-D", 30, true);

        mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-C", "IT-FAM-D", 20, true))))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-E", "IT-FAM-E", 20, true))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-E", "IT-FAM-F", -5, true))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("  ", "IT-FAM-F", 20, true))))
                .andExpect(status().isBadRequest());

        long existing = createRule("IT-FAM-G", "IT-FAM-H", 30, true);
        mockMvc.perform(put("/api/master/changeover-rules/{id}", existing)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-G", "IT-FAM-X", 30, true))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCanReadActiveRulesButNotInactiveOnesOrMutations() throws Exception {
        // 安全规则已收敛到方法层：启用数据是排产参考数据，任何登录账号可读；
        // includeInactive=true 与增改仍需 master:edit，OPERATOR 一律 403。
        mockMvc.perform(get("/api/master/changeover-rules"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/master/changeover-rules").param("includeInactive", "true"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                ruleBody("IT-FAM-X", "IT-FAM-Y", 20, true))))
                .andExpect(status().isForbidden());
    }

    private long createRule(String from, String to, int minutes, boolean active) throws Exception {
        String response = mockMvc.perform(post("/api/master/changeover-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(ruleBody(from, to, minutes, active))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private static Map<String, Object> ruleBody(String from, String to, int minutes, boolean active) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fromFamily", from);
        body.put("toFamily", to);
        body.put("changeoverMinutes", minutes);
        body.put("active", active);
        return body;
    }
}
