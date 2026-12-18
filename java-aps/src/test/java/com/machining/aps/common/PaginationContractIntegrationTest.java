package com.machining.aps.common;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 分页契约测试（架构优化 #4）。
 *
 * <p>三个进入分页改造的列表端点（订单、检验记录、审计）必须统一：
 * <ul>
 *   <li>返回 {items,total,page,size,pages} 信封；</li>
 *   <li>page 从 1 开始，非法 page（0/负数）归一化为 1；</li>
 *   <li>size 缺省 20，最大 200，超出被截断而不是报错；</li>
 *   <li>pages = ceil(total / size)。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class PaginationContractIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void auditEndpointFollowsPaginationContractAndCapsSize() throws Exception {
        mockMvc.perform(get("/api/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20));

        mockMvc.perform(get("/api/audit").param("page", "0").param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(PageRequests.MAX_SIZE));
    }

    @Test
    void qualityInspectionsEndpointFollowsPaginationContractAndCapsSize() throws Exception {
        mockMvc.perform(get("/api/quality/inspections").param("size", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(PageRequests.MAX_SIZE))
                .andExpect(jsonPath("$.pages").value(0));
    }

    @Test
    void orderEndpointCapsSizeAtSharedMaximum() throws Exception {
        mockMvc.perform(get("/api/orders").param("size", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.size").value(PageRequests.MAX_SIZE));
    }
}
