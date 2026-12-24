package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static java.util.concurrent.TimeUnit.SECONDS;

import com.crawlsight.api.ApiRequestFilter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

class ApiJobAdmissionTest {
    private static final int PORT = 49317;
    private static final String HOST = "127.0.0.1:" + PORT;
    private static final String ORIGIN = "http://" + HOST;
    private static final URI URL = URI.create("https://example.com/");

    private final ApiRequestFilter filter = new ApiRequestFilter();

    @Test
    void admitsCliAndSameOriginBrowserRequests() throws Exception {
        var completed = new CountDownLatch(2);
        var publicAddress = InetAddress.getByName("8.8.8.8");
        try (var jobs =
                service(
                        new DestinationPolicy(host -> List.of(publicAddress)),
                        approved -> completed.countDown())) {
            for (var request : List.of(post(HOST, null), post(HOST, ORIGIN))) {
                var response = new MockHttpServletResponse();
                filter.doFilter(
                        request,
                        response,
                        (input, output) -> {
                            jobs.submit(URL);
                            response.setStatus(202);
                        });
                assertEquals(202, response.getStatus());
            }
            assertTrue(completed.await(3, SECONDS));
            assertEquals(2, jobs.list().size());
        }
    }

    @Test
    void rejectsBadHeadersBeforeDispatchDnsOrJobCreation() throws Exception {
        var dnsLookups = new AtomicInteger();
        var executions = new AtomicInteger();
        var publicAddress = InetAddress.getByName("8.8.8.8");
        try (var jobs =
                service(
                        new DestinationPolicy(
                                host -> {
                                    dnsLookups.incrementAndGet();
                                    return List.of(publicAddress);
                                }),
                        approved -> executions.incrementAndGet())) {
            var forwarded = post("outside.example:" + PORT, null);
            forwarded.addHeader("Forwarded", "host=" + HOST);
            forwarded.addHeader("X-Forwarded-Host", HOST);
            var duplicateOrigin = post(HOST, ORIGIN);
            duplicateOrigin.addHeader("Origin", ORIGIN);
            for (var request :
                    List.of(
                            post("outside.example:" + PORT, null),
                            post("127.0.0.1:8080", null),
                            post(null, null),
                            post("127.0.0.1:no-port", null),
                            post(HOST, "null"),
                            post(HOST, "https://outside.example"),
                            forwarded,
                            duplicateOrigin)) {
                var response = new MockHttpServletResponse();
                filter.doFilter(request, response, (input, output) -> jobs.submit(URL));
                assertEquals(403, response.getStatus());
                assertEquals("application/json", response.getContentType());
            }

            var nonJson = post(HOST, ORIGIN);
            nonJson.setContentType("text/plain");
            var response = new MockHttpServletResponse();
            filter.doFilter(nonJson, response, (input, output) -> jobs.submit(URL));
            assertEquals(415, response.getStatus());
            assertTrue(jobs.list().isEmpty());
            assertEquals(0, dnsLookups.get());
            assertEquals(0, executions.get());
        }
    }

    @Test
    void acceptsHeadersButRejectsAProhibitedDestinationBeforeEnqueueing() throws Exception {
        var executions = new AtomicInteger();
        var privateAddress = InetAddress.getByName("10.0.0.1");
        try (var jobs =
                service(
                        new DestinationPolicy(host -> List.of(privateAddress)),
                        approved -> executions.incrementAndGet())) {
            assertThrows(
                    DestinationPolicy.ProhibitedDestinationException.class,
                    () ->
                            filter.doFilter(
                                    post(HOST, ORIGIN),
                                    new MockHttpServletResponse(),
                                    (input, output) -> jobs.submit(URL)));
            assertTrue(jobs.list().isEmpty());
            assertEquals(0, executions.get());
        }
    }

    private static CrawlJobService service(
            DestinationPolicy destinations, CrawlJobService.Work work) {
        return new CrawlJobService(
                destinations,
                work,
                new CrawlJobService.Limits(1, 2, Duration.ofSeconds(5), 10, Duration.ofMinutes(1)));
    }

    private static MockHttpServletRequest post(String host, String origin) {
        var request = new MockHttpServletRequest("POST", "/api/v1/jobs");
        request.setLocalPort(PORT);
        if (host != null) request.addHeader("Host", host);
        if (origin != null) request.addHeader("Origin", origin);
        request.setContentType("application/json; charset=UTF-8");
        request.setContent("{}".getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
