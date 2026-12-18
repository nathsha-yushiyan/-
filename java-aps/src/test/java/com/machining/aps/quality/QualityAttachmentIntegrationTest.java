package com.machining.aps.quality;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.AppUserDetailsService;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.put;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #100：质量证据附件——允许类型白名单、大小限制、权限分离、SHA-256、
 * 保留期下限（quality.retention_years，默认三年）以及不可通过普通接口删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class QualityAttachmentIntegrationTest {

    private static final long TEN_MB = 10L * 1024 * 1024;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private OrderService orderService;
    @Autowired
    private AppUserDetailsService userDetailsService;

    @Test
    void allowedTypesPersistSha256AndThreeYearRetentionAndDownloadRoundTrips() throws Exception {
        long inspectionId = createInspection();
        byte[] png = "fake-png-evidence".getBytes(StandardCharsets.UTF_8);

        String response = mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "首件照片.png", "image/png", png)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.inspectionId").value(inspectionId))
                .andExpect(jsonPath("$.originalName").value("首件照片.png"))
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andExpect(jsonPath("$.fileSize").value(png.length))
                .andExpect(jsonPath("$.sha256").value(sha256Hex(png)))
                .andExpect(jsonPath("$.uploadedBy").isNumber())
                .andReturn().getResponse().getContentAsString();
        long attachmentId = objectMapper.readTree(response).get("id").asLong();

        // 默认保留期不少于三年（quality.retention_years 默认 3）。
        LocalDateTime retention = LocalDateTime.parse(
                objectMapper.readTree(response).get("retentionUntil").asText());
        assertTrue(retention.isAfter(LocalDateTime.now().plusYears(3).minusMinutes(1)));

        // 其他允许类型同样可上传。
        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "report.txt", "text/plain",
                                "ok".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated());
        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "data.json", "application/json",
                                "{}".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated());

        // 元数据列表只暴露 SHA-256/大小等信息。
        mockMvc.perform(get("/api/quality/inspections/{id}/attachments", inspectionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.id == " + attachmentId + ")].sha256")
                        .value(org.hamcrest.Matchers.hasItem(sha256Hex(png))));
        mockMvc.perform(get("/api/quality/attachments/{id}", attachmentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sha256").value(sha256Hex(png)));

        // 下载内容与原始字节一致，且禁止嗅探、不缓存。
        byte[] downloaded = mockMvc.perform(get("/api/quality/attachments/{id}/download", attachmentId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(content().contentType("image/png"))
                .andReturn().getResponse().getContentAsByteArray();
        assertArrayEquals(png, downloaded);
    }

    @Test
    void rejectsDisallowedContentTypeDangerousExtensionEmptyAndOversizedFiles() throws Exception {
        long inspectionId = createInspection();

        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "tool.exe", "application/octet-stream",
                                "MZ".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isBadRequest());

        // 即使内容类型伪造为 PDF，危险扩展名仍被拦截。
        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "evil.exe", "application/pdf",
                                "%PDF-".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "empty.png", "image/png", new byte[0])))
                .andExpect(status().isBadRequest());

        byte[] oversized = new byte[(int) TEN_MB + 1];
        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "huge.png", "image/png", oversized)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void plannerWithViewOnlyCanReadMetadataButCannotUploadOrDownload() throws Exception {
        long attachmentId = asAdmin(() -> {
            long inspectionId = createInspection();
            String response = mockMvc.perform(upload(inspectionId,
                            new MockMultipartFile("file", "evidence.png", "image/png",
                                    "x".getBytes(StandardCharsets.UTF_8))))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            return objectMapper.readTree(response).get("id").asLong();
        });

        asUser("planner", () -> {
            long inspectionId = jdbcTemplate.queryForObject(
                    "SELECT inspection_id FROM quality_attachment WHERE id = ?",
                    Long.class, attachmentId);

            // quality:view：可看元数据列表与单个元数据。
            mockMvc.perform(get("/api/quality/inspections/{id}/attachments", inspectionId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1));
            mockMvc.perform(get("/api/quality/attachments/{id}", attachmentId))
                    .andExpect(status().isOk());

            // 上传与下载都要求 quality:attachment。
            mockMvc.perform(upload(inspectionId,
                            new MockMultipartFile("file", "more.png", "image/png",
                                    "y".getBytes(StandardCharsets.UTF_8))))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/quality/attachments/{id}/download", attachmentId))
                    .andExpect(status().isForbidden());
        });
    }

    @Test
    void retentionFloorIsConfigurableAndAttachmentFloorsToInspectionRetention() throws Exception {
        long inspectionId = createInspection();

        updateSetting("quality.retention_years", "5");
        // 请求的保留期早于最短期限：拒绝。
        mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "early.png", "image/png",
                                "a".getBytes(StandardCharsets.UTF_8)))
                        .param("retentionUntil", LocalDateTime.now().plusYears(1).toString()))
                .andExpect(status().isBadRequest());

        // 不传保留期：默认落到设置要求的五年。
        String defaulted = mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "five.png", "image/png",
                                "b".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        LocalDateTime defaultRetention = LocalDateTime.parse(
                objectMapper.readTree(defaulted).get("retentionUntil").asText());
        assertTrue(defaultRetention.isAfter(LocalDateTime.now().plusYears(5).minusMinutes(1)));

        // 显式更长的保留期按请求值保存。
        String custom = mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "seven.png", "image/png",
                                "c".getBytes(StandardCharsets.UTF_8)))
                        .param("retentionUntil", LocalDateTime.now().plusYears(7).toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        LocalDateTime customRetention = LocalDateTime.parse(
                objectMapper.readTree(custom).get("retentionUntil").asText());
        assertTrue(customRetention.isAfter(LocalDateTime.now().plusYears(7).minusMinutes(1)));

        // 检验记录保留期被延长到十年时，附件保留期至少与之持平，即使请求/默认值更短。
        LocalDateTime tenYears = LocalDateTime.now().plusYears(10);
        jdbcTemplate.update("UPDATE inspection_record SET retention_until = ? WHERE id = ?",
                tenYears, inspectionId);
        String floored = mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "ten.png", "image/png",
                                "d".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        LocalDateTime flooredRetention = LocalDateTime.parse(
                objectMapper.readTree(floored).get("retentionUntil").asText());
        assertTrue(flooredRetention.isAfter(tenYears.minusMinutes(1)));
    }

    @Test
    void attachmentHasNoDeleteEndpointAndRemainsDownloadable() throws Exception {
        long inspectionId = createInspection();
        byte[] bytes = "immutable".getBytes(StandardCharsets.UTF_8);
        String created = mockMvc.perform(upload(inspectionId,
                        new MockMultipartFile("file", "keep.png", "image/png", bytes)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long attachmentId = objectMapper.readTree(created).get("id").asLong();

        // 没有任何 DELETE 映射：证据在保留期内不可普通删除；不支持的方法返回 405
        // （客户端用法错误），不应污染 500 故障通道。
        mockMvc.perform(delete("/api/quality/attachments/{id}", attachmentId).with(csrf()))
                .andExpect(status().isMethodNotAllowed());

        // 删除尝试后内容仍可原样下载。
        mockMvc.perform(get("/api/quality/attachments/{id}/download", attachmentId))
                .andExpect(status().isOk())
                .andExpect(content().bytes(bytes));
    }

    private MockMultipartHttpServletRequestBuilder upload(long inspectionId, MockMultipartFile file) {
        return (MockMultipartHttpServletRequestBuilder) multipart(
                "/api/quality/inspections/{id}/attachments", inspectionId)
                .file(file)
                .with(csrf());
    }

    private long createInspection() throws Exception {
        DetailView order = createOrder();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", order.id());
        body.put("inspectionType", "IQC");
        body.put("result", "PENDING");
        String response = mockMvc.perform(com.machining.aps.support.TestRequests
                        .post("/api/quality/inspections")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private DetailView createOrder() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return orderService.create(new CreateRequest("IT-ATT-" + suffix,
                "IT-ATT-PROD-" + suffix, "虚拟附件产品", 2,
                LocalDateTime.of(2026, 12, 20, 18, 0), null,
                "small", "housing", true, true));
    }

    private void updateSetting(String key, String value) throws Exception {
        mockMvc.perform(put("/api/settings")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(key, value))))
                .andExpect(status().isOk());
    }

    private <T> T asAdmin(ThrowingSupplier<T> action) throws Exception {
        return asUser("admin", action);
    }

    private <T> T asUser(String username, ThrowingSupplier<T> action) throws Exception {
        SecurityContext previousHolder = SecurityContextHolder.getContext();
        SecurityContext previousTest = TestSecurityContextHolder.getContext();
        AppUserDetails user = (AppUserDetails) userDetailsService.loadUserByUsername(username);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        TestSecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previousHolder);
            TestSecurityContextHolder.setContext(previousTest);
        }
    }

    private void asUser(String username, ThrowingRunnable action) throws Exception {
        asUser(username, () -> {
            action.run();
            return null;
        });
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
