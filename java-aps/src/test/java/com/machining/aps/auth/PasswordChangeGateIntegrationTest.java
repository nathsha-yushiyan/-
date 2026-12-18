package com.machining.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PasswordChangeGateIntegrationTest {
    private static final String USERNAME = "gate-trial-user";
    private static final String INITIAL_PASSWORD = "GateTrial@123";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void mustChangeAccountIsBlockedUntilPasswordChanges() throws Exception {
        jdbcTemplate.update("""
                        INSERT INTO app_user (username, password_hash, display_name, role,
                                              person_code, active, must_change_password)
                        VALUES (?, ?, '【体验】闸门测试', 'PLANNER', NULL, 1, 1)
                        """,
                USERNAME, passwordEncoder.encode(INITIAL_PASSWORD));

        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "username", USERNAME, "password", INITIAL_PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);

        // 改密前：业务接口一律 403 PASSWORD_CHANGE_REQUIRED。
        mockMvc.perform(get("/api/master/lines").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        // 自助接口仍可访问。
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true));

        // 完成改密后同一会话立即放行。
        mockMvc.perform(put("/api/auth/password")
                        .session(session)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "currentPassword", INITIAL_PASSWORD,
                                "newPassword", "GateTrial@456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(false));
        mockMvc.perform(get("/api/master/lines").session(session))
                .andExpect(status().is2xxSuccessful());
    }
}
