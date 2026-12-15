package com.yimu.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yimu.aps.auth.UserAdminService.CreateUserRequest;
import com.yimu.aps.auth.UserAdminService.ResetPasswordRequest;
import com.yimu.aps.auth.UserAdminService.UpdateUserRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static com.yimu.aps.support.TestRequests.post;
import static com.yimu.aps.support.TestRequests.put;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class UserAdminIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void adminCreatesBoundOperatorUpdatesAndResetsPassword() throws Exception {
        String username = "op_" + UUID.randomUUID().toString().substring(0, 8);
        CreateUserRequest create = new CreateUserRequest(username, "虚拟操作员 B",
                "OPERATOR", "P02", "Initial@123");

        var createdResult = mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(create)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.personCode").value("P02"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();
        long userId = objectMapper.readTree(createdResult.getResponse().getContentAsByteArray())
                .get("id").asLong();

        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.username == '" + username + "')].id").isNotEmpty());

        UpdateUserRequest update = new UpdateUserRequest("虚拟操作员 B2",
                "OPERATOR", "P03", false);
        mockMvc.perform(put("/api/admin/users/{id}", userId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("虚拟操作员 B2"))
                .andExpect(jsonPath("$.personCode").value("P03"))
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/admin/users/{id}/reset-password", userId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new ResetPasswordRequest("Reset@123456"))))
                .andExpect(status().isOk());

        String hash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM app_user WHERE id = ?", String.class, userId);
        assertThat(passwordEncoder.matches("Reset@123456", hash)).isTrue();

        String detail = jdbcTemplate.queryForObject("""
                SELECT detail_json FROM audit_log
                WHERE action = 'USER_CREATED' AND entity_id = CAST(? AS CHAR) COLLATE utf8mb4_unicode_ci
                """, String.class, userId);
        assertThat(detail).doesNotContain("Initial@123").doesNotContain("password");
    }

    @Test
    void operatorMustBeBoundAndUsernameMustBeUnique() throws Exception {
        CreateUserRequest unbound = new CreateUserRequest("op_unbound", "未绑定操作员",
                "OPERATOR", null, "Initial@123");
        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(unbound)))
                .andExpect(status().isBadRequest());

        CreateUserRequest first = new CreateUserRequest("duplicate_user", "虚拟计划员",
                "PLANNER", null, "Initial@123");
        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(first)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(first)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"));
    }

    @Test
    void adminCannotRemoveOwnAdminRoleOrDisableSelf() throws Exception {
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        UpdateUserRequest demote = new UpdateUserRequest("管理员", "PLANNER", null, true);
        mockMvc.perform(put("/api/admin/users/{id}", adminId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(demote)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SELF_LOCKOUT"));
    }

    @Test
    @WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
    void plannerCannotManageUsers() throws Exception {
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isForbidden());
    }
}
