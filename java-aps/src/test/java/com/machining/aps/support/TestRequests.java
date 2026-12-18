package com.machining.aps.support;

import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

public final class TestRequests {
    private TestRequests() {
    }

    public static MockHttpServletRequestBuilder post(String urlTemplate, Object... uriVariables) {
        return MockMvcRequestBuilders.post(urlTemplate, uriVariables).with(csrf());
    }

    public static MockHttpServletRequestBuilder put(String urlTemplate, Object... uriVariables) {
        return MockMvcRequestBuilders.put(urlTemplate, uriVariables).with(csrf());
    }

    public static MockHttpServletRequestBuilder delete(String urlTemplate, Object... uriVariables) {
        return MockMvcRequestBuilders.delete(urlTemplate, uriVariables).with(csrf());
    }
}
