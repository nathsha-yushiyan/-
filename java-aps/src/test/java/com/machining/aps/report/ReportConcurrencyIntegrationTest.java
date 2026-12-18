package com.machining.aps.report;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.AppUserDetailsService;
import com.machining.aps.common.ApiException;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderService;
import com.machining.aps.report.ReportDtos.SubmitRequest;
import com.machining.aps.report.ReportDtos.SubmitResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class ReportConcurrencyIntegrationTest {
    @Autowired
    private ReportSubmissionService submissionService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private AppUserDetailsService userDetailsService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long orderId;
    private long operationId;

    @BeforeEach
    void createFixture() {
        authenticatePlanner();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DetailView order = orderService.create(new CreateRequest("IT-CONC-" + suffix,
                "IT-CONC-" + suffix, "虚拟并发产品", 5,
                LocalDateTime.of(2026, 12, 20, 18, 0), null,
                "small", "housing", true, true));
        orderId = order.id();
        operationId = jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = 1",
                Long.class, orderId);
    }

    @AfterEach
    void cleanup() {
        if (orderId > 0) {
            jdbcTemplate.update("""
                    DELETE FROM work_report WHERE order_operation_id IN
                        (SELECT id FROM order_operation WHERE order_id = ?)
                    """, orderId);
            jdbcTemplate.update("""
                    DELETE FROM lot_operation WHERE lot_id IN
                        (SELECT id FROM production_lot WHERE order_id = ?)
                    """, orderId);
            jdbcTemplate.update("DELETE FROM delivery_batch WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM production_lot WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM order_readiness WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM order_route_option WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM order_operation WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM sales_order WHERE id = ?", orderId);
        }
        SecurityContextHolder.clearContext();
    }

    @Test
    void concurrentSameIdempotencyKeyCreatesOnlyOneReport() throws Exception {
        String key = UUID.randomUUID().toString();
        SubmitRequest request = request(5, key);
        List<Outcome> outcomes = runConcurrently(2, index -> {
            SubmitResult result = submissionService.submit(request);
            return new Outcome(result.duplicate() ? "DUPLICATE" : "CREATED");
        });

        assertThat(outcomes).extracting(Outcome::state)
                .containsExactlyInAnyOrder("CREATED", "DUPLICATE");
        assertThat(countReports()).isEqualTo(1);
        assertThat(completedQty()).isEqualTo(5);
    }

    @Test
    void concurrentDifferentKeysCannotExceedPlannedQuantity() throws Exception {
        int attempts = 8;
        List<Outcome> outcomes = runConcurrently(attempts, index -> {
            try {
                submissionService.submit(request(1, UUID.randomUUID().toString()));
                return new Outcome("CREATED");
            } catch (ApiException exception) {
                return new Outcome(exception.code());
            }
        });

        long created = outcomes.stream().filter(outcome -> "CREATED".equals(outcome.state())).count();
        long rejected = outcomes.stream().filter(outcome ->
                "REPORT_QTY_EXCEEDED".equals(outcome.state())
                        || "ORDER_COMPLETED".equals(outcome.state())).count();
        assertThat(created).isEqualTo(5);
        assertThat(rejected).isEqualTo(3);
        assertThat(countReports()).isEqualTo(5);
        assertThat(completedQty()).isEqualTo(5);
    }

    private List<Outcome> runConcurrently(int count, Worker worker) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    authenticatePlanner();
                    ready.countDown();
                    if (!start.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent workers did not start in time");
                    }
                    try {
                        return worker.run(index);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(45, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private SubmitRequest request(int goodQty, String key) {
        return new SubmitRequest(operationId, goodQty, 0, null, "M03", "P01", key);
    }

    private int countReports() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?",
                Integer.class, operationId);
    }

    private int completedQty() {
        return jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?",
                Integer.class, operationId);
    }

    private void authenticatePlanner() {
        AppUserDetails details = (AppUserDetails) userDetailsService.loadUserByUsername("planner");
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(details, null, details.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @FunctionalInterface
    private interface Worker {
        Outcome run(int index);
    }

    private record Outcome(String state) {
    }
}
