package com.machining.aps.master;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.master.CalendarRequests.ExceptionRequest;
import com.machining.aps.master.CalendarRequests.ShiftRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static com.machining.aps.support.TestRequests.delete;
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
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class CalendarApiIntegrationTest {
    private static final int TEST_WEEKDAY = 7;
    private static final int TEST_START = 17;
    private static final LocalDate TEST_DATE = LocalDate.of(2035, 2, 3);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void maintainsShiftsAndDateExceptionsWithValidationAndConflictChecks() throws Exception {
        ShiftRequest shift = new ShiftRequest(TEST_WEEKDAY, TEST_START, 47, true);
        mockMvc.perform(post("/api/master/calendar/shifts")
                        .contentType(APPLICATION_JSON)
                        .content(json(shift)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shifts[?(@.weekday == " + TEST_WEEKDAY
                        + " && @.startMinute == " + TEST_START + ")].endMinute").value(47));
        long shiftId = jdbcTemplate.queryForObject("""
                SELECT id FROM weekly_shift
                WHERE weekday = ? AND start_minute = ?
                """, Long.class, TEST_WEEKDAY, TEST_START);

        mockMvc.perform(post("/api/master/calendar/shifts")
                        .contentType(APPLICATION_JSON)
                        .content(json(shift)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHIFT_EXISTS"));
        mockMvc.perform(put("/api/master/calendar/shifts/{id}", shiftId)
                        .contentType(APPLICATION_JSON)
                        .content(json(new ShiftRequest(TEST_WEEKDAY, 40, 30, true))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/master/calendar/shifts/{id}", shiftId)
                        .contentType(APPLICATION_JSON)
                        .content(json(new ShiftRequest(TEST_WEEKDAY, TEST_START, 59, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shifts[?(@.id == " + shiftId + ")].active").value(false));

        ExceptionRequest holiday = new ExceptionRequest(TEST_DATE, false, 480, 600,
                "  虚拟停电  ");
        mockMvc.perform(post("/api/master/calendar/exceptions")
                        .contentType(APPLICATION_JSON)
                        .content(json(holiday)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exceptions[?(@.exceptionDate == '" + TEST_DATE
                        + "')].working").value(false));
        long exceptionId = jdbcTemplate.queryForObject(
                "SELECT id FROM calendar_exception WHERE exception_date = ?",
                Long.class, TEST_DATE);
        assertThatExceptionTimesCleared(exceptionId);

        mockMvc.perform(post("/api/master/calendar/exceptions")
                        .contentType(APPLICATION_JSON)
                        .content(json(holiday)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CALENDAR_EXCEPTION_EXISTS"));

        mockMvc.perform(put("/api/master/calendar/exceptions/{id}", exceptionId)
                        .contentType(APPLICATION_JSON)
                        .content(json(new ExceptionRequest(TEST_DATE, true, null, null, null))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/master/calendar/exceptions/{id}", exceptionId)
                        .contentType(APPLICATION_JSON)
                        .content(json(new ExceptionRequest(TEST_DATE, true, 480, 1080,
                                " 虚拟临时班 "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exceptions[?(@.id == " + exceptionId
                        + ")].startMinute").value(480))
                .andExpect(jsonPath("$.exceptions[?(@.id == " + exceptionId
                        + ")].note").value("虚拟临时班"));

        mockMvc.perform(delete("/api/master/calendar/exceptions/{id}", exceptionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exceptions[?(@.id == " + exceptionId + ")]").isEmpty());
        mockMvc.perform(delete("/api/master/calendar/exceptions/{id}", exceptionId))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/master/calendar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shifts").isArray())
                .andExpect(jsonPath("$.exceptions").isArray());
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotModifyCalendar() throws Exception {
        mockMvc.perform(post("/api/master/calendar/shifts")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ShiftRequest(TEST_WEEKDAY, TEST_START, 47, true))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/master/calendar/exceptions")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ExceptionRequest(TEST_DATE, false, null, null, null))))
                .andExpect(status().isForbidden());
    }

    private void assertThatExceptionTimesCleared(long exceptionId) {
        var row = jdbcTemplate.queryForMap(
                "SELECT start_minute, end_minute, note FROM calendar_exception WHERE id = ?",
                exceptionId);
        org.assertj.core.api.Assertions.assertThat(row.get("start_minute")).isNull();
        org.assertj.core.api.Assertions.assertThat(row.get("end_minute")).isNull();
        org.assertj.core.api.Assertions.assertThat(row.get("note")).isEqualTo("虚拟停电");
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }
}
