package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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

class CrawlJobsIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JOBS = "/api/v1/jobs";

    @Test
    void runsPinnedCrawlPublishesProgressAndReturnsAnAuditReport() throws Exception {
        try (var site = new Site();
                var jobs = jobs(site.origin())) {
            MockMvc api = mvc(jobs);
            String job = submit(api, site.origin(), 2);
            assertTrue(site.slowStarted.await(5, TimeUnit.SECONDS));
            var running = read(api, job);
            assertEquals("RUNNING", running.path("state").asString());
            assertEquals(1, running.at("/progress/attemptedPages").asInt());
            assertEquals(2, running.at("/progress/discoveredUrls").asInt());
            assertEquals(
                    409,
                    api.perform(local(get(job + "/report"))).andReturn().getResponse().getStatus());
            assertEquals(
                    409,
                    api.perform(local(get(job + "/report/action-plan")))
                            .andReturn()
                            .getResponse()
                            .getStatus());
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
            var plan = read(api, job + "/report/action-plan");
            assertEquals("MISSING_PAGE_TITLE", plan.at("/issues/0/rule").asString());
            assertEquals("P2", plan.at("/issues/0/priority").asString());
            assertEquals(report, read(api, job + "/report"));
        }
    }

    @Test
    void cancelsAnInFlightPinnedRequestWithoutContinuingTheCrawl() throws Exception {
        try (var site = new Site(1000);
                var jobs =
                        jobs(
                                site.origin(),
                                null,
                                null,
                                new CrawlJobService.Budget(1000, 2000, 400, 600))) {
            MockMvc api = mvc(jobs);
            var accepted =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(
                                                    JSON.writeValueAsString(
                                                            java.util.Map.of(
                                                                    "url",
                                                                    site.origin().toString(),
                                                                    "preset",
                                                                    "LARGE"))))
                            .andReturn()
                            .getResponse();
            assertEquals(202, accepted.getStatus());
            String job = accepted.getHeader("Location");
            assertTrue(site.slowStarted.await(5, TimeUnit.SECONDS));
            var running = read(api, job);
            assertEquals(1000, running.path("maxPages").asInt());
            assertEquals(401, running.at("/progress/discoveredUrls").asInt());
            assertEquals(400, running.at("/progress/pendingUrls").asInt());
            var cancelled = api.perform(local(post(job + "/cancel"))).andReturn().getResponse();
            assertEquals(200, cancelled.getStatus());
            assertEquals(
                    "CANCELLED",
                    JSON.readTree(cancelled.getContentAsByteArray()).path("state").asString());
            site.release.countDown();
            jobs.close();
            assertEquals(0, site.additionalRequests.get());
            assertEquals(1, read(api, job).at("/progress/attemptedPages").asInt());
            assertEquals(
                    409,
                    api.perform(local(get(job + "/report"))).andReturn().getResponse().getStatus());
        }
    }

    @Test
    void onlyAuthorizesTheExactFixtureOriginAndRejectsInvalidRequests() throws Exception {
        try (var site = new Site();
                var jobs = jobs(site.origin())) {
            MockMvc api = mvc(jobs);
            var denied =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(
                                                    "{\"url\":\"http://127.0.0.1:"
                                                            + (site.origin().getPort() == 81
                                                                    ? 82
                                                                    : 81)
                                                            + "/\"}"))
                            .andReturn()
                            .getResponse();
            assertEquals(403, denied.getStatus());
            assertEquals(
                    "DESTINATION_PROHIBITED",
                    JSON.readTree(denied.getContentAsByteArray()).path("code").asString());

            var invalid =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(
                                                    "{\"url\":\""
                                                            + site.origin()
                                                            + "\",\"maxPages\":51}"))
                            .andReturn()
                            .getResponse();
            assertEquals(400, invalid.getStatus());
            assertEquals(0, read(api, JOBS).size());
            assertEquals(0, site.requests.get());
            assertEquals(
                    404,
                    api.perform(local(get(JOBS + "/00000000-0000-0000-0000-000000000000")))
                            .andReturn()
                            .getResponse()
                            .getStatus());
        }
    }

    @Test
    void appliesScopeDepthQueryLimitsAndRedirectLoopThroughTheApi() throws Exception {
        var requested = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        String path = exchange.getRequestURI().getPath();
                        requested.add(exchange.getRequestURI().toString());
                        if (path.equals("/docs/loop") || path.equals("/docs/next")) {
                            exchange.getResponseHeaders()
                                    .set("Location", path.equals("/docs/loop") ? "next" : "loop");
                            exchange.sendResponseHeaders(302, -1);
                            return;
                        }
                        boolean robots = path.equals("/robots.txt");
                        String body =
                                robots
                                        ? "User-agent: *\nDisallow: /docs/private"
                                        : path.equals("/docs/item")
                                                ? "<a href='/docs/deep'>Depth</a>"
                                                : """
                                                <a href='/docs/item?id=1&amp;utm_source=one'>One</a>
                                                <a href='/docs/item?id=1&amp;utm_source=two'>Duplicate</a>
                                                <a href='/docs/item?id=2'>Two</a>
                                                <a href='/docs/item?id=3'>Three</a>
                                                <a href='/docs/loop'>Redirect</a>
                                                <a href='/docs/private'>Robots</a>
                                                <a href='/docs/excluded'>Excluded</a>
                                                <a href='/docs-old/outside'>Outside</a>
                                                """;
                        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders()
                                .set("Content-Type", robots ? "text/plain" : "text/html");
                        exchange.sendResponseHeaders(200, bytes.length);
                        exchange.getResponseBody().write(bytes);
                    }
                });
        server.start();
        URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        try (var jobs = jobs(origin)) {
            var api = mvc(jobs);
            String body =
                    """
                    {"url":"%sdocs/","delayMillis":100,"scope":{
                      "subdirectory":"/docs","maxDepth":2,"removeTrackingParameters":true,
                      "maxQueryVariantsPerPath":2,"additionalSeeds":["%sdocs/seed"],
                      "includePaths":["/docs"],"excludeRegex":["excluded$","deep$"],"maxRedirectHops":2}}
                    """
                            .formatted(origin, origin);
            var invalid =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(body.replace("excluded$", "[")))
                            .andReturn()
                            .getResponse();
            assertEquals(400, invalid.getStatus());
            assertTrue(requested.isEmpty());
            var accepted =
                    api.perform(local(post(JOBS)).contentType("application/json").content(body))
                            .andReturn()
                            .getResponse();
            assertEquals(202, accepted.getStatus(), accepted.getContentAsString());
            String job = accepted.getHeader("Location");
            await(api, job, "COMPLETED");
            var report = read(api, job + "/report");
            assertEquals(
                    List.of(
                            "/robots.txt",
                            "/docs/",
                            "/docs/seed",
                            "/docs/item?id=1",
                            "/docs/item?id=2",
                            "/docs/loop",
                            "/docs/next"),
                    List.copyOf(requested));
            assertEquals(2, report.at("/configuration/scope/maxDepth").asInt());
            assertTrue(report.at("/coverage/redirectChains/0/loop").asBoolean());
            assertEquals(302, report.at("/coverage/redirectChains/0/hops/0/status").asInt());
            assertTrue(report.at("/coverage/filteredUrls").toString().contains("QUERY_VARIANTS"));
            assertTrue(report.at("/coverage/filteredUrls").toString().contains("SUBDIRECTORY"));
            assertTrue(report.at("/coverage/urls").toString().contains("SKIPPED_ROBOTS"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void auditsSitemapsAndKeepsBlockedOrUnvisitedEntriesUnverified() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        var requested = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        String path = exchange.getRequestURI().getPath();
                        requested.add(path);
                        int status = 200;
                        String body =
                                switch (path) {
                                    case "/robots.txt" ->
                                            "User-agent: *\nDisallow: /private\nSitemap: "
                                                    + origin.resolve("index.xml");
                                    case "/" ->
                                            "<title>Home</title><a href='/linked'>Linked</a><a"
                                                    + " href='/linked-missing'>Missing from"
                                                    + " sitemap</a>";
                                    case "/sitemap.xml" ->
                                            sitemapXml(
                                                    "urlset",
                                                    "url",
                                                    origin.resolve("linked").toString());
                                    case "/oversized.xml.gz" -> " ".repeat(2 * 1024 * 1024 + 1);
                                    case "/index.xml" ->
                                            sitemapXml(
                                                    "sitemapindex",
                                                    "sitemap",
                                                    origin.resolve("nested.xml").toString());
                                    case "/nested.xml" ->
                                            sitemapXml(
                                                    "sitemapindex",
                                                    "sitemap",
                                                    origin.resolve("pages.xml.gz").toString(),
                                                    origin.resolve("index.xml").toString(),
                                                    "https://example.test/external.xml");
                                    case "/pages.xml.gz" ->
                                            sitemapXml(
                                                    "urlset",
                                                    "url",
                                                    origin.resolve("missing").toString(),
                                                    origin.resolve("unavailable").toString(),
                                                    origin.resolve("redirect").toString(),
                                                    origin.resolve("noindex").toString(),
                                                    origin.resolve("canonical").toString(),
                                                    origin.resolve("canonical").toString(),
                                                    origin.resolve("private").toString(),
                                                    origin.resolve("excluded").toString(),
                                                    "not-a-url",
                                                    origin.resolve("orphan").toString());
                                    case "/malformed.xml" -> "<urlset><url></urlset>";
                                    case "/doctype.xml" ->
                                            "<!DOCTYPE urlset SYSTEM 'external.dtd'><urlset/>";
                                    case "/canonical" ->
                                            "<title>Canonical</title><link rel='canonical'"
                                                    + " href='/linked'>";
                                    case "/orphan" ->
                                            "<title>Orphan candidate</title><a"
                                                    + " href='/orphan'>Self</a>";
                                    default -> "<title>Fixture</title>";
                                };
                        if (path.equals("/missing")
                                || path.equals("/sitemap_index.xml")
                                || path.equals("/sitemap.xml.gz")) status = 404;
                        if (path.equals("/unavailable")) status = 503;
                        if (path.equals("/redirect")) {
                            status = 301;
                            exchange.getResponseHeaders().set("Location", "/linked");
                        }
                        if (path.equals("/noindex"))
                            exchange.getResponseHeaders().set("X-Robots-Tag", "noindex");
                        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                        if (path.endsWith(".xml.gz") && status == 200) {
                            var compressed = new java.io.ByteArrayOutputStream();
                            try (var gzip = new java.util.zip.GZIPOutputStream(compressed)) {
                                gzip.write(bytes);
                            }
                            bytes = compressed.toByteArray();
                        }
                        exchange.getResponseHeaders()
                                .set(
                                        "Content-Type",
                                        path.equals("/robots.txt")
                                                ? "text/plain"
                                                : path.contains(".xml")
                                                        ? "application/xml"
                                                        : "text/html");
                        exchange.sendResponseHeaders(status, bytes.length);
                        exchange.getResponseBody().write(bytes);
                    }
                });
        server.start();
        try (var jobs = jobs(origin)) {
            var api = mvc(jobs);
            var options =
                    java.util.Map.of(
                            "enabled",
                            true,
                            "urls",
                            List.of(
                                    origin.resolve("malformed.xml").toString(),
                                    origin.resolve("doctype.xml").toString(),
                                    origin.resolve("oversized.xml.gz").toString()));
            var scope =
                    java.util.Map.of(
                            "sitemaps",
                            options,
                            "excludePaths",
                            List.of("/excluded"),
                            "maxDepth",
                            1);
            var accepted =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(
                                                    JSON.writeValueAsString(
                                                            java.util.Map.of(
                                                                    "url",
                                                                    origin.toString(),
                                                                    "delayMillis",
                                                                    100,
                                                                    "scope",
                                                                    scope))))
                            .andReturn()
                            .getResponse();
            assertEquals(202, accepted.getStatus(), accepted.getContentAsString());
            String job = accepted.getHeader("Location");
            await(api, job, "COMPLETED");
            var report = read(api, job + "/report");
            var sitemap = report.path("sitemap");
            assertEquals(4, sitemap.path("sitemapsProcessed").asInt());
            assertEquals(11, sitemap.path("totalUrls").asInt());
            assertEquals(1, sitemap.path("invalidUrls").asInt());
            assertEquals(1, sitemap.path("excludedUrls").asInt());
            assertTrue(sitemap.path("documents").toString().contains("CYCLE"));
            assertTrue(sitemap.path("documents").toString().contains("CROSS_ORIGIN"));
            assertTrue(sitemap.path("documents").toString().contains("Malformed or unsupported"));
            assertTrue(
                    sitemap.path("documents")
                            .toString()
                            .contains("Sitemap fetch or decompression failed."));
            assertTrue(sitemap.path("urls").toString().contains("2026-12-19"));
            assertTrue(sitemap.path("urls").toString().contains("ROBOTS_BLOCKED"));
            assertTrue(sitemap.path("potentialOrphanCandidates").toString().contains("/orphan"));
            assertTrue(
                    sitemap.path("linkedUrlsMissingFromSitemaps")
                            .toString()
                            .contains("/linked-missing"));
            assertTrue(sitemap.path("incomplete").asBoolean());
            assertTrue(
                    !requested.contains("/excluded")
                            && !requested.contains("/private")
                            && !requested.contains("/external.dtd"));
            var findings = new java.util.HashSet<String>();
            for (var item : report.path("findings")) findings.add(item.at("/key/rule").asString());
            assertTrue(
                    findings.containsAll(
                            List.of(
                                    "SITEMAP_URL_4XX",
                                    "SITEMAP_URL_5XX",
                                    "SITEMAP_URL_REDIRECT",
                                    "SITEMAP_URL_NOINDEX",
                                    "SITEMAP_URL_CANONICAL_ELSEWHERE",
                                    "SITEMAP_DUPLICATE_URL",
                                    "SITEMAP_INVALID_URL")));
            var limited =
                    api.perform(
                                    local(post(JOBS))
                                            .contentType("application/json")
                                            .content(
                                                    JSON.writeValueAsString(
                                                            java.util.Map.of(
                                                                    "url",
                                                                    origin.toString(),
                                                                    "delayMillis",
                                                                    100,
                                                                    "scope",
                                                                    scope,
                                                                    "maxPages",
                                                                    1))))
                            .andReturn()
                            .getResponse();
            assertEquals(202, limited.getStatus(), limited.getContentAsString());
            String limitedJob = limited.getHeader("Location");
            await(api, limitedJob, "COMPLETED");
            var limitedReport = read(api, limitedJob + "/report");
            assertTrue(
                    limitedReport.path("sitemap").path("urls").toString().contains("UNVERIFIED"));
            var comparison =
                    com.crawlsight.compare.CrawlComparison.standard()
                            .compare(report, limitedReport);
            assertTrue(
                    comparison.changes().stream()
                            .anyMatch(
                                    change ->
                                            change.key().rule().equals("SITEMAP_URL_4XX")
                                                    && change.status()
                                                            == com.crawlsight.compare
                                                                    .CrawlComparison.Status
                                                                    .UNVERIFIED));
        } finally {
            server.stop(0);
        }
    }

    private static String sitemapXml(String root, String element, String... urls) {
        var body =
                new StringBuilder("<")
                        .append(root)
                        .append(" xmlns='http://www.sitemaps.org/schemas/sitemap/0.9'>");
        for (String url : urls) {
            body.append("<")
                    .append(element)
                    .append("><loc>")
                    .append(url)
                    .append("</loc><lastmod>2026-12-19</lastmod></")
                    .append(element)
                    .append(">");
        }
        return body.append("</").append(root).append(">").toString();
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(
            named = "crawlsight.test.postgres",
            matches = "true")
    void persistsRealApiCrawlAndStopsAdmissionWhenTheLeaseConnectionDies() throws Exception {
        try (var postgres =
                        new org.testcontainers.postgresql.PostgreSQLContainer(
                                "postgres:17-alpine");
                var site = new Site()) {
            postgres.start();
            var source =
                    new org.springframework.jdbc.datasource.DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            org.flywaydb.core.Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            var transactions =
                    new org.springframework.transaction.support.TransactionTemplate(
                            new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                                    source));
            var history =
                    new com.crawlsight.persistence.CrawlHistory(
                            jdbc,
                            transactions,
                            new com.crawlsight.persistence.CrawlHistory.StorageLimits(
                                    Duration.ofDays(30), 2, 10, 1024 * 1024));
            String job;
            JsonNode report;
            try (var lease =
                            new CrawlJobConfiguration.ExecutionLease(
                                    history.acquireExecutionLease());
                    var jobs = jobs(site.origin(), history, lease)) {
                var api = mvc(jobs);
                job = submit(api, site.origin(), 2);
                assertTrue(site.slowStarted.await(5, TimeUnit.SECONDS));
                assertEquals(
                        "RUNNING",
                        jdbc.queryForObject("SELECT state FROM crawl_jobs", String.class));
                site.release.countDown();
                await(api, job, "COMPLETED");
                report = read(api, job + "/report");
                assertEquals("MISSING_PAGE_TITLE", report.at("/findings/0/key/rule").asString());
                assertEquals(3, site.requests.get());
                assertEquals(
                        report,
                        JSON.readTree(
                                jdbc.queryForObject(
                                        "SELECT payload FROM audit_reports", byte[].class)));
                verifyHistory(api, history, site, job, report);
                int completedRequests = site.requests.get();
                var full =
                        api.perform(
                                        local(post(JOBS))
                                                .contentType("application/json")
                                                .content("{\"url\":\"" + site.origin() + "\"}"))
                                .andReturn()
                                .getResponse();
                assertEquals(507, full.getStatus());
                assertEquals(
                        "JOB_STORAGE_FULL",
                        JSON.readTree(full.getContentAsByteArray()).path("code").asString());
                assertEquals(completedRequests, site.requests.get());
                assertEquals(
                        Boolean.TRUE,
                        jdbc.queryForObject(
                                """
                                SELECT pg_terminate_backend(pid) FROM pg_locks
                                WHERE locktype = 'advisory' AND granted AND objsubid = 1
                                """,
                                Boolean.class));
                long deadline = System.nanoTime() + Duration.ofSeconds(7).toNanos();
                while (!lease.lost() && System.nanoTime() < deadline) Thread.sleep(20);
                assertTrue(lease.lost());
                var savedJob =
                        history.find(java.util.UUID.fromString(job.substring(JOBS.length() + 1)))
                                .orElseThrow();
                org.junit.jupiter.api.Assertions.assertThrows(
                        org.springframework.dao.DataAccessException.class,
                        () -> history.progress(savedJob));
                org.junit.jupiter.api.Assertions.assertThrows(
                        org.springframework.dao.DataAccessException.class,
                        () -> history.terminal(savedJob));
                org.junit.jupiter.api.Assertions.assertThrows(
                        org.springframework.dao.DataAccessException.class,
                        () -> history.update(savedJob, CrawlJob.State.RUNNING));
                var denied =
                        api.perform(
                                        local(post(JOBS))
                                                .contentType("application/json")
                                                .content("{\"url\":\"" + site.origin() + "\"}"))
                                .andReturn()
                                .getResponse();
                assertEquals(503, denied.getStatus());
                assertEquals(
                        2, jdbc.queryForObject("SELECT count(*) FROM crawl_jobs", Integer.class));
                assertEquals(completedRequests, site.requests.get());
            }
            try (var lease =
                            new CrawlJobConfiguration.ExecutionLease(
                                    history.acquireExecutionLease());
                    var jobs = jobs(site.origin(), history, lease)) {
                assertEquals(report, read(mvc(jobs), job + "/report"));
            }
        }
    }

    private static void verifyHistory(
            MockMvc jobsApi,
            com.crawlsight.persistence.CrawlHistory history,
            Site site,
            String first,
            JsonNode report)
            throws Exception {
        String second = submit(jobsApi, site.origin(), 1);
        await(jobsApi, second, "COMPLETED");
        var api =
                MockMvcBuilders.standaloneSetup(
                                new com.crawlsight.api.HistoryApiController(history))
                        .addFilters(new ApiRequestFilter())
                        .build();
        String root = "/api/v1/history";
        var websites = read(api, root + "/websites");
        assertEquals(1, websites.path("items").size());
        String website = root + "/websites/" + websites.at("/items/0/id").asString();
        String before = first.substring(JOBS.length() + 1);
        String after = second.substring(JOBS.length() + 1);

        var newest = read(api, website + "/jobs?size=1&page=0");
        assertEquals(after, newest.at("/items/0/id").asString());
        assertTrue(newest.path("hasMore").asBoolean());
        var older = read(api, website + "/jobs?size=1&page=1");
        assertEquals(before, older.at("/items/0/id").asString());
        assertEquals(false, older.path("hasMore").asBoolean());
        assertEquals(report, read(api, root + "/reports/" + before));
        assertEquals(
                read(jobsApi, first + "/report/action-plan"),
                read(api, root + "/reports/" + before + "/action-plan"));
        assertEquals(
                1, read(api, root + "/reports/" + before + "/summary").path("findings").asInt());
        assertEquals(after, read(api, website + "/summary").path("jobId").asString());
        var comparison = read(api, root + "/compare?before=" + before + "&after=" + after);
        assertEquals(1, comparison.path("changes").size());
        assertEquals(
                400,
                api.perform(local(get(website + "/jobs?size=51")))
                        .andReturn()
                        .getResponse()
                        .getStatus());
        assertEquals(
                404,
                api.perform(local(get(root + "/reports/" + java.util.UUID.randomUUID())))
                        .andReturn()
                        .getResponse()
                        .getStatus());
    }

    private static CrawlJobService jobs(URI fixture) {
        return jobs(fixture, null, null);
    }

    private static CrawlJobService jobs(
            URI fixture,
            com.crawlsight.persistence.CrawlHistory history,
            CrawlJobConfiguration.ExecutionLease lease) {
        return jobs(fixture, history, lease, CrawlJobService.Budget.DEFAULT);
    }

    private static CrawlJobService jobs(
            URI fixture,
            com.crawlsight.persistence.CrawlHistory history,
            CrawlJobConfiguration.ExecutionLease lease,
            CrawlJobService.Budget budget) {
        var fetcher = new HttpFetcher();
        var crawler = new SiteCrawler(new PageInspector(fetcher, new HtmlPageParser()), fetcher);
        var policy = new DestinationPolicy(host -> fail("Unexpected DNS lookup: " + host), fixture);
        return CrawlJobConfiguration.createJobs(
                policy,
                crawler,
                new SeoAuditEngine(List.of(new MissingPageTitle())),
                history,
                lease,
                budget);
    }

    private static MockMvc mvc(CrawlJobService jobs) {
        return MockMvcBuilders.standaloneSetup(new CrawlJobController(jobs))
                .addFilters(new ApiRequestFilter())
                .build();
    }

    private static MockHttpServletRequestBuilder local(MockHttpServletRequestBuilder request) {
        return request.header("Host", "127.0.0.1:8766")
                .with(
                        mock -> {
                            mock.setLocalPort(8766);
                            return mock;
                        });
    }

    private static String submit(MockMvc api, URI origin, int maxPages) throws Exception {
        var response =
                api.perform(
                                local(post(JOBS))
                                        .contentType("application/json")
                                        .content(
                                                "{\"url\":\""
                                                        + origin
                                                        + "\",\"maxPages\":"
                                                        + maxPages
                                                        + ",\"delayMillis\":100}"))
                        .andReturn()
                        .getResponse();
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
            this(0);
        }

        private Site(int extraLinks) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/robots.txt",
                    exchange -> reply(exchange, "text/plain", "User-agent: *\nDisallow:"));
            var homepage = new StringBuilder("<title>Fixture</title><a href='/slow'>Next</a>");
            for (int i = 0; i < extraLinks; i++) {
                homepage.append("<a href='/extra/").append(i).append("'>Extra</a>");
            }
            server.createContext(
                    "/", exchange -> reply(exchange, "text/html", homepage.toString()));
            server.createContext(
                    "/slow",
                    exchange -> {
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
            server.createContext(
                    "/extra",
                    exchange -> {
                        additionalRequests.incrementAndGet();
                        reply(exchange, "text/html", "<title>Extra</title>");
                    });
            server.start();
        }

        private void reply(HttpExchange exchange, String contentType, String body)
                throws IOException {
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
