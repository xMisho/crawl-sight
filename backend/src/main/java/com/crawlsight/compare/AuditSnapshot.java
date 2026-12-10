package com.crawlsight.compare;

import com.crawlsight.model.SeoFinding.Key;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

record AuditSnapshot(Map<Key, Finding> findings, CrawlEvidence coverage, URI startOrigin) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    static AuditSnapshot read(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            return fromJson(JSON.readTree(input));
        } catch (IOException | JacksonException | IllegalArgumentException exception) {
            throw new IOException("Could not read audit report " + path + ": " + exception.getMessage(), exception);
        }
    }

    static AuditSnapshot fromJson(JsonNode report) {
        if (report == null || !report.isObject()) {
            throw new IllegalArgumentException("Expected a JSON report object.");
        }
        JsonNode version = report.path("schemaVersion");
        if (!version.isIntegralNumber() || version.asLong() != 1) {
            throw new IllegalArgumentException("Expected a report with schemaVersion 1.");
        }

        Map<Key, Finding> findings = new LinkedHashMap<>();
        for (JsonNode row : array(report.path("findings"), "findings")) {
            JsonNode key = row.path("key");
            var finding = new Finding(new Key(text(key, "rule"), CrawlEvidence.url(text(key, "source")),
                    text(key, "target"), text(key, "qualifier")), text(row, "message"),
                    row.path("severity").asString(null), row.path("category").asString(null),
                    row.path("evidence"));
            findings.merge(finding.key(), finding, (first, second) -> first.unverified() ? second : first);
        }

        Map<URI, JsonNode> coverage = new HashMap<>();
        for (JsonNode row : array(report.path("coverage").path("urls"), "coverage.urls")) {
            URI url = CrawlEvidence.url(text(row, "url"));
            if (coverage.putIfAbsent(url, row) != null) {
                throw new IllegalArgumentException("Duplicate coverage URL: " + url);
            }
        }
        return new AuditSnapshot(findings, new CrawlEvidence(coverage), startOrigin(report.path("startUrl")));
    }

    private static URI startOrigin(JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        try {
            return CrawlEvidence.url(value.asString()).resolve("/");
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Iterable<JsonNode> array(JsonNode node, String field) {
        if (!node.isArray()) {
            throw new IllegalArgumentException("Expected an array at " + field + ".");
        }
        return node;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString()) {
            throw new IllegalArgumentException("Expected a string for " + field + ".");
        }
        return value.asString();
    }

    record Finding(Key key, String message, String severity, String category, JsonNode evidence) {
        boolean unverified() {
            return key.rule().equals("HREFLANG_RECIPROCITY") && evidence.path("outcome").asString("").equals("UNVERIFIED");
        }
    }
}
