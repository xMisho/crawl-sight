package com.crawlsight.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ComparisonConcurrencyTest {
    @Test
    void boundsConcurrentComparisonsAndReleasesSlotsAfterErrors() throws Exception {
        var filter = new ApiRequestFilter();
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> dispatchAndWait(filter, entered, release));
            var second = workers.submit(() -> dispatchAndWait(filter, entered, release));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var rejected = new MockHttpServletResponse();
                filter.doFilter(
                        comparison(),
                        rejected,
                        (request, response) -> {
                            throw new AssertionError("Excess comparison reached the handler.");
                        });
                assertEquals(429, rejected.getStatus());
                assertTrue(rejected.getContentAsString().contains("COMPARISON_BUSY"));
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        }

        assertThrows(
                ServletException.class,
                () ->
                        filter.doFilter(
                                comparison(),
                                new MockHttpServletResponse(),
                                (request, response) -> {
                                    throw new ServletException("Fixture handler failure");
                                }));
        var accepted = new MockHttpServletResponse();
        filter.doFilter(comparison(), accepted, (request, response) -> accepted.setStatus(204));
        assertEquals(204, accepted.getStatus());
    }

    private static Void dispatchAndWait(
            ApiRequestFilter filter, CountDownLatch entered, CountDownLatch release)
            throws Exception {
        filter.doFilter(
                comparison(),
                new MockHttpServletResponse(),
                (request, response) -> {
                    entered.countDown();
                    try {
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new ServletException(exception);
                    }
                });
        return null;
    }

    private static MockHttpServletRequest comparison() {
        var request = new MockHttpServletRequest("POST", "/api/v1/compare");
        request.setLocalPort(8080);
        request.addHeader("Host", "127.0.0.1:8080");
        request.setContentType("application/json");
        request.setContent(new byte[] {'{', '}'});
        return request;
    }
}
