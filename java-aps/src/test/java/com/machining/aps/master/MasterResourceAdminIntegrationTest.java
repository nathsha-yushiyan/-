package com.machining.aps.master;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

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
class MasterResourceAdminIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void maintainsWorkGroupEquipmentEfficiencyPersonAndQualification() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String groupCode = "G" + suffix;
        String equipmentCode = "E" + suffix;
        String personCode = "P" + suffix;

        mockMvc.perform(post("/api/master/work-groups")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.WorkGroupRequest(
                                groupCode, "虚拟班组", "flex", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workGroups[?(@.code == '" + groupCode + "')].lineCode")
                        .value("flex"));

        var efficiency = new ResourceAdminRequests.GroupEfficiencyRequest("MILL", 1.25, 4);
        var equipment = new ResourceAdminRequests.EquipmentRequest(equipmentCode, "虚拟加工中心",
                "MILL", "虚拟规格", "600×500", 3, 2, true,
                List.of("flex"), List.of(efficiency));
        mockMvc.perform(post("/api/master/equipment")
                        .contentType(APPLICATION_JSON)
                        .content(json(equipment)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].precisionLevel")
                        .value(3))
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].efficiencies[0].batchCapacity")
                        .value(4));

        var updatedEquipment = new ResourceAdminRequests.EquipmentRequest(equipmentCode, "虚拟加工中心 B",
                "MILL", null, "700×500", 4, 1, false,
                List.of("flex"), List.of(efficiency));
        mockMvc.perform(put("/api/master/equipment/{code}", equipmentCode)
                        .contentType(APPLICATION_JSON)
                        .content(json(updatedEquipment)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].active")
                        .value(false));

        var person = new ResourceAdminRequests.PersonRequest(personCode, "虚拟高级人员",
                "高级", groupCode, "CERT-IT", LocalDate.of(2027, 12, 31),
                LocalDate.of(2026, 1, 1), true, List.of(equipmentCode));
        mockMvc.perform(post("/api/master/people")
                        .contentType(APPLICATION_JSON)
                        .content(json(person)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].equipmentCodes[0]")
                        .value(equipmentCode))
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].groupCode")
                        .value(groupCode));

        mockMvc.perform(get("/api/master/resources").param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].active")
                        .value(false))
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].certificateNo")
                        .value("CERT-IT"));

        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')]").isEmpty());
    }

    @Test
    void routeHoursUpdateCanDesignateEquipmentAndOmittingFieldKeepsIt() throws Exception {
        var all = new RouteHoursRequest(List.of(
                new RouteHoursRequest.OperationHours(1, 12.0, 2.0, "M01"),
                new RouteHoursRequest.OperationHours(2, 10.0, 1.5, ""),
                new RouteHoursRequest.OperationHours(3, 8.0, 1.0, null)));
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(all)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"))
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.operations[2].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()));

        // 未知机台 / 已停用机台 → 400
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteHoursRequest(List.of(
                                new RouteHoursRequest.OperationHours(1, 12.0, 2.0, "NO-SUCH"))))))
                .andExpect(status().isBadRequest());

        // 旧调用方不带 designatedEquipmentCode（3 参数构造）→ 保持原指定不变
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteHoursRequest(List.of(
                                new RouteHoursRequest.OperationHours(1, 13.0, 2.1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotChangeMasterDataOrReadInactiveCertificateFields() throws Exception {
        var request = new ResourceAdminRequests.WorkGroupRequest(
                "GOP" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                "越权班组", null, true);
        mockMvc.perform(post("/api/master/work-groups")
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/master/resources").param("includeInactive", "true"))
                .andExpect(status().isForbidden());
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }
}
