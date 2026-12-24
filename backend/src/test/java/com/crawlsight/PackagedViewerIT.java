package com.crawlsight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

class PackagedViewerIT {
    private static final Pattern ADDRESS =
            Pattern.compile("CrawlSight report viewer: (http://127\\.0\\.0\\.1:[0-9]+)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path directory;

    @Test
    void packagedViewerServesAssetsAndComparesCurrentAndLegacySamples() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Path jar = Path.of(System.getProperty("crawlsight.jar"));
        Path reports = jar.getParent().getParent().getParent().resolve("demo/reports");
        Path log = directory.resolve("viewer.log");
        Process viewer =
                new ProcessBuilder(java.toString(), "-jar", jar.toString(), "view", "0")
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            URI origin = awaitViewer(viewer, log);
            assertTrue(get(client, origin.resolve("/")).contains("id=\"severity\""));
            assertTrue(get(client, origin.resolve("/app.js")).contains("canonicalDestinations"));
            assertTrue(
                    get(client, origin.resolve("/style.css")).contains(".finding-classification"));

            JsonNode changes = compare(client, origin, reports.resolve("full"));
            assertEquals(21, changes.size());
            for (String rule :
                    new String[] {
                        "CONFLICTING_CANONICALS",
                        "DUPLICATE_PAGE_TITLE",
                        "CANONICAL_TARGET_ERROR",
                        "HREFLANG_TARGET_ERROR",
                        "CONFLICTING_INDEXABILITY"
                    }) {
                var finding =
                        changes.values().stream()
                                .filter(change -> change.at("/key/rule").asString().equals(rule))
                                .findFirst()
                                .orElseThrow();
                assertEquals("RESOLVED", finding.path("status").asString());
                assertEquals("MEDIUM", finding.path("severity").asString());
                assertEquals(
                        rule.equals("HREFLANG_TARGET_ERROR") ? "INTERNATIONAL_SEO" : "ON_PAGE",
                        finding.path("category").asString());
            }

            JsonNode legacy = compare(client, origin, reports);
            assertEquals(4, legacy.size());
            assertTrue(legacy.get(0).path("severity").isNull());
        } finally {
            viewer.destroyForcibly();
            assertTrue(viewer.waitFor(5, TimeUnit.SECONDS));
        }
    }

    private static URI awaitViewer(Process viewer, Path log) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (viewer.isAlive() && System.nanoTime() < deadline) {
            var match = ADDRESS.matcher(Files.readString(log));
            if (match.find()) return URI.create(match.group(1));
            Thread.sleep(25);
        }
        throw new AssertionError("Packaged viewer failed to start: " + Files.readString(log));
    }

    private static String get(HttpClient client, URI address) throws Exception {
        return send(client, HttpRequest.newBuilder(address).GET());
    }

    private static JsonNode compare(HttpClient client, URI origin, Path reports) throws Exception {
        String body =
                JSON.writeValueAsString(
                        Map.of(
                                "before", JSON.readTree(reports.resolve("before.json")),
                                "after", JSON.readTree(reports.resolve("after.json"))));
        var request =
                HttpRequest.newBuilder(origin.resolve("/compare"))
                        .header("Content-Type", "application/json")
                        .header("Origin", origin.toString())
                        .POST(HttpRequest.BodyPublishers.ofString(body));
        return JSON.readTree(send(client, request)).path("changes");
    }

    private static String send(HttpClient client, HttpRequest.Builder request) throws Exception {
        var response =
                client.send(
                        request.timeout(Duration.ofSeconds(5)).build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return response.body();
    }
}
