package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.machining.aps.support.TestRequests.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ScheduleFlowIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void previewsPersistsTaskSnapshotsPublishesAndCompares() throws Exception {
        MvcResult previewResult = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"integration test"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.status").value("DRAFT"))
                .andExpect(jsonPath("$.run.metrics.total").isNumber())
                .andExpect(jsonPath("$.tasks[0].orderOperationId").isNumber())
                .andReturn();

        JsonNode preview = body(previewResult);
        long firstRunId = preview.path("run").path("id").asLong();
        int totalTasks = preview.path("run").path("metrics").path("totalTasks").asInt();
        assertThat(firstRunId).isPositive();
        assertThat(totalTasks).isPositive();
        assertThat(preview.path("tasks")).hasSize(totalTasks);
        for (JsonNode task : preview.path("tasks")) {
            assertThat(task.path("orderOperationId").asLong()).isPositive();
            assertThat(task.has("opIndex")).isTrue();
        }

        mockMvc.perform(get("/api/schedule/runs/{id}", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(firstRunId))
                .andExpect(jsonPath("$.orders[0].orderId").isNumber());

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.run.publishedAt").isNotEmpty());

        mockMvc.perform(get("/api/schedule/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(firstRunId));

        mockMvc.perform(post("/api/schedule/runs/{id}/baseline", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.baseline").value(true));

        MvcResult secondResult = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"ORDER_CHANGE","note":"second preview"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.parentRunId").value(firstRunId))
                .andExpect(jsonPath("$.comparison").exists())
                .andReturn();
        long secondRunId = body(secondResult).path("run").path("id").asLong();

        mockMvc.perform(get("/api/schedule/compare")
                        .param("baseRunId", Long.toString(firstRunId))
                        .param("currentRunId", Long.toString(secondRunId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").isNumber())
                .andExpect(jsonPath("$.machineChanges").isNumber())
                .andExpect(jsonPath("$.impacts").isArray());

        mockMvc.perform(get("/api/schedule/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(secondRunId))
                .andExpect(jsonPath("$[1].id").value(firstRunId));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
