package com.machining.aps.importer;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.web.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Raises Spring Boot's default 1MB multipart ceiling so the importer's own
 * 10MB validation can return a controlled error after reading the upload.
 */
@Configuration
public class ImportMultipartConfig {
    @Bean
    public MultipartConfigElement multipartConfigElement() {
        MultipartConfigFactory factory = new MultipartConfigFactory();
        factory.setMaxFileSize(DataSize.ofBytes(SpreadsheetParser.MAX_FILE_BYTES));
        factory.setMaxRequestSize(DataSize.ofBytes(
                SpreadsheetParser.MAX_FILE_BYTES + 1024L * 1024L));
        return factory.createMultipartConfig();
    }
}
