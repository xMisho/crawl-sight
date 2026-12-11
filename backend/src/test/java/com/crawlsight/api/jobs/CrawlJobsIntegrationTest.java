package com.crawlsight.api.jobs;

import com.crawlsight.analysis.MissingPageTitle;
import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.api.ApiRequestFilter;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.http.HttpFetcher;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.inspection.PageInspector;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CrawlJobsIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JOBS = "/api/v1/jobs";

    @Test
    void runsPinnedCrawlPublishesProgressAndReturnsAnAuditReport() throws Exception {
        try (var site = new Site(); var jobs = jobs(site.origin())) {
            MockMvc api = mvc(jobs);
            String job = submit(api, site.origin(), 2);
            assertTrue(site.slowStarted.await(5, TimeUnit.SECONDS));
            var running = read(api, job);
            assertEquals("RUNNING", running.path("state").asString());
            assertEquals(1, running.at("/progress/attemptedPages").asInt());
            assertEquals(2, running.at("/progress/discoveredUrls").asInt());
            assertEquals(409, api.perform(local(get(job + "/report"))).andReturn().getResponse().getStatus());
            assertEquals(1, read(api, JOBS).size());

            site.release.countDown();
            var complete = await(api, job, "COMPLETED");
            assertEquals(2, complete.at("/progress/attemptedPages").asInt());
            JsonNode report = read(api, job + "/report");
            assertEquals(1, report.path("schemaVersion").asInt());
            assertEquals(site.origin().toString(), report.path("startUrl").asString());
            assertEquals(3, report.at("/coverage/urls").size());
            assertEquals("UNVISITED", report.at("/coverage/urls/2/state").asString());
            assertEquals("MISSING_PAGE_TITLE", report.at("/findings/0/key/rule").asString());
        }
    }

    @Test
    void cancelsAnInFlightPinnedRequestWithoutContinuingTheCrawl() throws Exception {
        try (var site = new Site(); var jobs = jobs(site.origin())) {
            MockMvc api = mvc(jobs);
            String job = submit(api, site.origin(), 4);
            assertTrue(site.slowStarted.await(5, TimeUnit.SECONDS));
            var cancelled = api.perform(local(post(job + "/cancel"))).andReturn().getResponse();
            assertEquals(200, cancelled.getStatus());
            assertEquals("CANCELLED", JSON.readTree(cancelled.getContentAsByteArray()).path("state").asString());
            site.release.countDown();
            jobs.close();
            assertEquals(0, site.additionalRequests.get());
            assertEquals(1, read(api, job).at("/progress/attemptedPages").asInt());
            assertEquals(409, api.perform(local(get(job + "/report"))).andReturn().getResponse().getStatus());
        }
    }

    @Test
    void onlyAuthorizesTheExactFixtureOriginAndRejectsInvalidRequests() throws Exception {
        try (var site = new Site(); var jobs = jobs(site.origin())) {
            MockMvc api = mvc(jobs);
            var denied = api.perform(local(post(JOBS)).contentType("application/json")
                    .content("{\"url\":\"http://127.0.0.1:" + (site.origin().getPort() == 81 ? 82 : 81) + "/\"}"))
                    .andReturn().getResponse();
            assertEquals(403, denied.getStatus());
            assertEquals("DESTINATION_PROHIBITED", JSON.readTree(denied.getContentAsByteArray()).path("code").asString());

            var invalid = api.perform(local(post(JOBS)).contentType("application/json")
                    .content("{\"url\":\"" + site.origin() + "\",\"maxPages\":51}")).andReturn().getResponse();
            assertEquals(400, invalid.getStatus());
            assertEquals(0, read(api, JOBS).size());
            assertEquals(0, site.requests.get());
            assertEquals(404, api.perform(local(get(JOBS + "/00000000-0000-0000-0000-000000000000")))
                    .andReturn().getResponse().getStatus());
        }
    }

    private static CrawlJobService jobs(URI fixture) {
        var fetcher = new HttpFetcher();
        var crawler = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
        var policy = new DestinationPolicy(host -> fail("Unexpected DNS lookup: " + host), fixture);
        return CrawlJobConfiguration.createJobs(policy, crawler, new SeoAuditEngine(List.of(new MissingPageTitle())));
    }

    private static MockMvc mvc(CrawlJobService jobs) {
        return MockMvcBuilders.standaloneSetup(new CrawlJobController(jobs))
                .addFilters(new ApiRequestFilter()).build();
    }

    private static MockHttpServletRequestBuilder local(MockHttpServletRequestBuilder request) {
        return request.header("Host", "127.0.0.1:8766").with(mock -> {
            mock.setLocalPort(8766);
            return mock;
        });
    }

    private static String submit(MockMvc api, URI origin, int maxPages) throws Exception {
        var response = api.perform(local(post(JOBS)).contentType("application/json")
                .content("{\"url\":\"" + origin + "\",\"maxPages\":" + maxPages + ",\"delayMillis\":100}"))
                .andReturn().getResponse();
        assertEquals(202, response.getStatus(), response.getContentAsString());
        return response.getHeader("Location");
    }

    private static JsonNode read(MockMvc api, String path) throws Exception {
        var response = api.perform(local(get(path))).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return JSON.readTree(response.getContentAsByteArray());
    }

    private static JsonNode await(MockMvc api, String path, String state) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        JsonNode current;
        do {
            current = read(api, path);
            if (current.path("state").asString().equals(state)) return current;
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        return fail("Expected " + state + ", got " + current);
    }

    private static final class Site implements AutoCloseable {
        private final HttpServer server;
        private final CountDownLatch slowStarted = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger requests = new AtomicInteger();
        private final AtomicInteger additionalRequests = new AtomicInteger();

        private Site() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/robots.txt", exchange -> reply(exchange, "text/plain", "User-agent: *\nDisallow:"));
            server.createContext("/", exchange -> reply(exchange, "text/html", "<title>Fixture</title><a href='/slow'>Next</a>"));
            server.createContext("/slow", exchange -> {
                slowStarted.countDown();
                try {
                    if (release.await(10, TimeUnit.SECONDS)) {
                        reply(exchange, "text/html", "<a href='/extra'>Extra</a>");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.createContext("/extra", exchange -> {
                additionalRequests.incrementAndGet();
                reply(exchange, "text/html", "<title>Extra</title>");
            });
            server.start();
        }

        private void reply(HttpExchange exchange, String contentType, String body) throws IOException {
            try (exchange) {
                requests.incrementAndGet();
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }

        URI origin() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }
}
