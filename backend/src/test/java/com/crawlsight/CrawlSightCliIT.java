package com.crawlsight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

class CrawlSightCliIT {
    @TempDir Path directory;

    @Test
    void packagedCrawlWritesJsonAndAllCsvReports() throws Exception {
        try (Fixture site = new Fixture(200)) {
            Path json = directory.resolve("report.json");
            Path hreflang = directory.resolve("hreflang.csv");
            Path broken = directory.resolve("broken links.csv");
            Path invalid = directory.resolve("invalid-hreflang.csv");
            var result =
                    run(
                            "crawl",
                            site.url("/"),
                            "4",
                            "--delay-ms",
                            "1",
                            "--max-discovered",
                            "20",
                            "--max-pending",
                            "10",
                            "--json",
                            json.toString(),
                            "--csv",
                            hreflang.toString(),
                            "--broken-links-csv",
                            broken.toString(),
                            "--invalid-hreflang-csv",
                            invalid.toString());

            assertEquals(0, result.exitCode(), result.output());
            Path jar = Path.of(System.getProperty("crawlsight.jar"));
            String version =
                    readJson(
                                    jar.getParent()
                                            .getParent()
                                            .getParent()
                                            .resolve("dashboard/package.json"))
                            .path("version")
                            .asString();
            assertEquals("crawl-sight-" + version + ".jar", jar.getFileName().toString());
            assertEquals("CrawlSight/" + version, site.userAgent);
            assertTrue(
                    result.output().contains("Missing page title: " + site.url("/untitled")),
                    result.output());

            JsonNode report = readJson(json);
            assertEquals(1, report.path("schemaVersion").asInt());
            assertEquals(site.url("/"), report.path("startUrl").asString());
            var startedAt = Instant.parse(report.path("startedAt").asString());
            var finishedAt = Instant.parse(report.path("finishedAt").asString());
            assertFalse(finishedAt.isBefore(startedAt));
            assertEquals(4, report.at("/configuration/maxPages").asInt());
            assertEquals(20, report.at("/configuration/maxDiscoveredUrls").asInt());
            assertEquals(10, report.at("/configuration/maxPendingUrls").asInt());
            assertEquals(1, report.at("/configuration/delayMillis").asInt());
            assertEquals("UNVISITED", report.at("/coverage/urls/4/state").asString());
            assertEquals(site.url("/later"), report.at("/coverage/urls/4/url").asString());
            assertTrue(report.at("/architecture/incomplete").asBoolean());
            assertEquals(site.url("/"), report.at("/architecture/seeds/0").asString());
            assertTrue(
                    report.at("/architecture/edges").values().stream()
                            .anyMatch(
                                    edge ->
                                            site.url("/later")
                                                    .equals(edge.path("target").asString())));

            var rules = new ArrayList<String>();
            report.path("findings")
                    .forEach(finding -> rules.add(finding.at("/key/rule").asString()));
            assertEquals(
                    List.of(
                            "BROKEN_INTERNAL_LINK",
                            "BROKEN_INTERNAL_LINK",
                            "HREFLANG_RECIPROCITY",
                            "INVALID_HREFLANG",
                            "MISSING_HTML_LANGUAGE",
                            "MISSING_HTML_LANGUAGE",
                            "MISSING_HTML_LANGUAGE",
                            "MISSING_PAGE_TITLE",
                            "POTENTIALLY_THIN_CONTENT",
                            "POTENTIALLY_THIN_CONTENT",
                            "POTENTIALLY_THIN_CONTENT",
                            "SHORT_META_DESCRIPTION",
                            "SHORT_META_DESCRIPTION",
                            "SHORT_META_DESCRIPTION",
                            "SHORT_TITLE",
                            "SHORT_TITLE"),
                    rules);
            assertEquals(
                    List.of(
                            "outcome,language,source_url,target_url",
                            quotedRow("missing return link", "tr", site.url("/"), site.url("/tr"))),
                    Files.readAllLines(hreflang));
            assertEquals(
                    List.of(
                            "source_url,target_url,status_code",
                            quotedRow(site.url("/"), site.url("/gone"), "404"),
                            quotedRow(site.url("/untitled"), site.url("/gone"), "404")),
                    Files.readAllLines(broken));
            assertEquals(
                    List.of(
                            "source_url,language,raw_target,reason",
                            quotedRow(
                                    site.url("/"),
                                    "en-UK",
                                    "/",
                                    "Unknown or reserved ISO 3166-1 alpha-2 region code")),
                    Files.readAllLines(invalid));
        }
    }

    @Test
    void robotsFailureReturnsOneAndStillWritesDiagnosticJson() throws Exception {
        try (Fixture site = new Fixture(503)) {
            Path json = directory.resolve("blocked.json");
            Path csv = directory.resolve("blocked.csv");
            var result =
                    run(
                            "crawl",
                            site.url("/"),
                            "4",
                            "--json",
                            json.toString(),
                            "--csv",
                            csv.toString());

            assertEquals(1, result.exitCode(), result.output());
            assertTrue(result.output().contains("Crawl blocked."), result.output());
            assertFalse(Files.exists(csv));
            JsonNode report = readJson(json);
            assertEquals("HTTP 503", report.at("/coverage/robotsError").asString());
            assertEquals(10_000, report.at("/configuration/maxDiscoveredUrls").asInt());
            assertEquals(2_000, report.at("/configuration/maxPendingUrls").asInt());
            assertEquals(1_000, report.at("/configuration/delayMillis").asInt());
        }
    }

    @Test
    void packagedSinglePageInspectionAndUsageErrorsHaveExpectedExitCodes() throws Exception {
        try (Fixture site = new Fixture(200)) {
            var inspection = run(site.url("/"));
            assertEquals(0, inspection.exitCode(), inspection.output());
            assertTrue(inspection.output().contains("Title: Home"), inspection.output());
        }

        var usage = run("crawl");
        assertEquals(2, usage.exitCode(), usage.output());
        assertTrue(usage.output().contains("Usage:"), usage.output());
    }

    @Test
    void comparesFixedHreflangAndLimitedRecrawlOffline() throws Exception {
        Path before = directory.resolve("before.json");
        Path after = directory.resolve("after.json");
        Path limited = directory.resolve("limited.json");
        try (Fixture site = new Fixture(200)) {
            writeCrawl(site, before, "10");
            site.returnLink = true;
            writeCrawl(site, after, "10");
            writeCrawl(site, limited, "1");
        }

        var fullResult = run("compare", before.toString(), after.toString());
        assertEquals(0, fullResult.exitCode(), fullResult.output());
        assertTrue(
                fullResult.output().contains("Resolved: 1\n  HREFLANG_RECIPROCITY [tr]"),
                fullResult.output());
        assertTrue(fullResult.output().contains("Still present: 22"), fullResult.output());
        assertTrue(
                fullResult.output().contains("FEW_INCOMING_INTERNAL_LINKS"), fullResult.output());

        Path partialReport = directory.resolve("limited-comparison.json");
        var partialResult =
                run(
                        "compare",
                        before.toString(),
                        limited.toString(),
                        "--json",
                        partialReport.toString());
        assertEquals(0, partialResult.exitCode(), partialResult.output());
        assertTrue(partialResult.output().contains("Resolved: 0"), partialResult.output());
        var changes = readJson(partialReport).path("changes").values();
        assertTrue(
                changes.stream()
                        .anyMatch(
                                change ->
                                        change.at("/key/rule")
                                                        .asString()
                                                        .equals("HREFLANG_RECIPROCITY")
                                                && change.path("status")
                                                        .asString()
                                                        .equals("UNVERIFIED")));
        assertTrue(
                changes.stream()
                        .anyMatch(
                                change ->
                                        change.at("/key/rule").asString().equals("SHORT_TITLE")
                                                && change.path("status")
                                                        .asString()
                                                        .equals("UNVERIFIED")));
        assertTrue(
                partialResult.output().contains("(target not verified)"), partialResult.output());
    }

    @Test
    void packagedComparisonExportsVersionedEvidenceAndPreservesExistingFiles() throws Exception {
        Path jar = Path.of(System.getProperty("crawlsight.jar"));
        Path samples = jar.getParent().getParent().getParent().resolve("demo/reports");
        Path before = samples.resolve("full/before.json");
        Path after = samples.resolve("full/after.json");
        Path output = directory.resolve("comparison output.json");
        var result =
                run("compare", before.toString(), after.toString(), "--json", output.toString());
        assertEquals(0, result.exitCode(), result.output());
        assertEquals(run("compare", before.toString(), after.toString()).output(), result.output());

        JsonNode report = readJson(output);
        assertEquals(1, report.path("schemaVersion").asInt());
        assertTrue(report.path("originMismatch").isNull());
        assertEquals(21, report.path("changes").size());
        var duplicate =
                report.path("changes").values().stream()
                        .filter(
                                change ->
                                        change.at("/key/rule")
                                                .asString()
                                                .equals("DUPLICATE_PAGE_TITLE"))
                        .findFirst()
                        .orElseThrow();
        assertEquals("RESOLVED", duplicate.path("status").asString());
        assertEquals("MEDIUM", duplicate.path("severity").asString());
        assertEquals("ON_PAGE", duplicate.path("category").asString());
        assertEquals(2, duplicate.at("/before/findingEvidence/urls").size());
        assertTrue(duplicate.at("/after/findingEvidence").isNull());
        assertTrue(
                duplicate.at("/after/observations").values().stream()
                        .anyMatch(
                                row ->
                                        row.at("/observation/html/title")
                                                .asString("")
                                                .equals("Product FAQ")));

        var overwrite =
                run("compare", before.toString(), after.toString(), "--json", output.toString());
        assertEquals(1, overwrite.exitCode(), overwrite.output());
        assertEquals(report, readJson(output));
        assertEquals(2, run("compare", before.toString(), after.toString(), "--json").exitCode());
        assertEquals(
                2,
                run("compare", before.toString(), after.toString(), "--other", output.toString())
                        .exitCode());

        Path legacy = directory.resolve("legacy.json");
        var legacyResult =
                run(
                        "compare",
                        samples.resolve("before.json").toString(),
                        samples.resolve("after.json").toString(),
                        "--json",
                        legacy.toString());
        assertEquals(0, legacyResult.exitCode(), legacyResult.output());
        var legacyChanges = readJson(legacy).path("changes");
        assertEquals(4, legacyChanges.size());
        assertTrue(legacyChanges.get(0).path("severity").isNull());

        Path invalid = directory.resolve("invalid.json");
        Files.writeString(invalid, "{\"schemaVersion\":2}");
        Path invalidOutput = directory.resolve("invalid-output.json");
        assertEquals(
                1,
                run(
                                "compare",
                                invalid.toString(),
                                after.toString(),
                                "--json",
                                invalidOutput.toString())
                        .exitCode());
        assertFalse(Files.exists(invalidOutput));
    }

    private void writeCrawl(Fixture site, Path destination, String limit) throws Exception {
        var result =
                run(
                        "crawl",
                        site.url("/"),
                        limit,
                        "--delay-ms",
                        "1",
                        "--json",
                        destination.toString());
        assertEquals(0, result.exitCode(), result.output());
    }

    private ProcessResult run(String... args) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Path jar = Path.of(System.getProperty("crawlsight.jar"));
        var command = new ArrayList<>(List.of(java.toString(), "-jar", jar.toString()));
        command.addAll(List.of(args));
        Path log = Files.createTempFile(directory, "cli-", ".log");
        Process process =
                new ProcessBuilder(command)
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try {
            assertTrue(
                    process.waitFor(30, TimeUnit.SECONDS),
                    () -> "Packaged CLI timed out: " + command);
            return new ProcessResult(process.exitValue(), Files.readString(log));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static JsonNode readJson(Path path) throws IOException {
        return JsonMapper.builder().build().readTree(Files.readString(path));
    }

    private static String quotedRow(String... fields) {
        return "\"" + String.join("\",\"", fields) + "\"";
    }

    private record ProcessResult(int exitCode, String output) {}

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private volatile boolean returnLink;
        private volatile String userAgent;

        Fixture(int robotsStatus) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            respond("/robots.txt", robotsStatus, "text/plain", "User-agent: *\nDisallow:\n");
            respond(
                    "/",
                    200,
                    "text/html",
                    """
                    <html><head>
                      <title>Home</title>
                      <meta name="description" content="Home page">
                      <link rel="canonical" href="/">
                      <link rel="alternate" hreflang="tr" href="/tr">
                      <link rel="alternate" hreflang="en" href="/">
                      <link rel="alternate" hreflang="en-UK" href="/">
                    </head><body>
                      <h1>Home</h1><a href="/tr">Turkish</a><a href="/gone">Gone</a>
                      <a href="/untitled">Untitled</a><a href="/later">Later</a>
                    </body></html>
                    """);
            respond(
                    "/tr",
                    200,
                    "text/html",
                    () ->
                            "<title>Türkçe</title>"
                                    + onPageMetadata("/tr", "Turkish landing page")
                                    + "<link rel='alternate' hreflang='tr' href='/tr'>"
                                    + (returnLink
                                            ? "<link rel='alternate' hreflang='en' href='/'>"
                                            : "")
                                    + "<h1>Türkçe</h1>");
            respond("/gone", 404, "text/html", "Not found");
            respond(
                    "/untitled",
                    200,
                    "text/html",
                    onPageMetadata("/untitled", "Untitled example")
                            + "<h1>Example</h1><a href='/gone'>Also gone</a>");
            respond(
                    "/later",
                    200,
                    "text/html",
                    "<title>Later</title>"
                            + onPageMetadata("/later", "Later example")
                            + "<h1>Later</h1>");
            server.start();
        }

        private static String onPageMetadata(String path, String description) {
            return "<meta name='description' content='"
                    + description
                    + "'><link rel='canonical' href='"
                    + path
                    + "'>";
        }

        private void respond(String path, int status, String contentType, String body) {
            respond(path, status, contentType, () -> body);
        }

        private void respond(String path, int status, String contentType, Supplier<String> body) {
            server.createContext(
                    path,
                    exchange -> {
                        try (exchange) {
                            userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
                            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                            exchange.getResponseHeaders()
                                    .set("Content-Type", contentType + "; charset=UTF-8");
                            exchange.sendResponseHeaders(status, bytes.length);
                            exchange.getResponseBody().write(bytes);
                        }
                    });
        }

        String url(String path) {
            return "http://127.0.0.1:" + server.getAddress().getPort() + path;
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
