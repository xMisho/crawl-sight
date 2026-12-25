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

record AuditSnapshot(
        Map<Key, Finding> findings,
        CrawlEvidence coverage,
        URI startOrigin,
        JsonNode sitemapScope,
        Map<URI, Integer> sitemapResponses,
        java.util.Set<String> processedSitemaps,
        boolean completeSitemapInventory,
        com.crawlsight.model.MetadataThresholds metadataThresholds,
        ArchitectureEvidence architecture) {
    private static final JsonMapper JSON =
            JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    static AuditSnapshot read(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            return fromJson(JSON.readTree(input));
        } catch (IOException | JacksonException | IllegalArgumentException exception) {
            throw new IOException(
                    "Could not read audit report " + path + ": " + exception.getMessage(),
                    exception);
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
            var finding =
                    new Finding(
                            new Key(
                                    text(key, "rule"),
                                    CrawlEvidence.url(text(key, "source")),
                                    target(key),
                                    qualifier(key)),
                            text(row, "message"),
                            row.path("severity").asString(null),
                            row.path("category").asString(null),
                            row.path("evidence"));
            findings.merge(
                    finding.key(), finding, (first, second) -> first.unverified() ? second : first);
        }

        Map<URI, JsonNode> coverage = new HashMap<>();
        var originals = new java.util.HashSet<String>();
        for (JsonNode row : array(report.path("coverage").path("urls"), "coverage.urls")) {
            String raw = text(row, "url");
            URI url = CrawlEvidence.url(raw);
            if (!originals.add(raw))
                throw new IllegalArgumentException("Duplicate coverage URL: " + url);
            // Legacy crawls could fetch both IRI and ASCII spellings. Never use disagreeing
            // observations as proof of a fix. Keep the original rows untouched.
            coverage.merge(
                    url,
                    row,
                    (first, second) -> {
                        if (!first.isObject()) return first;
                        var left = (tools.jackson.databind.node.ObjectNode) first.deepCopy();
                        var right = (tools.jackson.databind.node.ObjectNode) second.deepCopy();
                        left.remove("url");
                        right.remove("url");
                        return left.equals(right)
                                ? first
                                : tools.jackson.databind.node.MissingNode.getInstance();
                    });
        }
        var sitemapResponses = new HashMap<URI, Integer>();
        var sitemap = report.path("sitemap");
        for (var row : sitemap.path("urls")) {
            if (!"FETCHED".equals(row.path("outcome").asString(""))) continue;
            var url = row.path("declaration").path("url");
            var status = row.path("statusCode");
            if (url.isString() && status.isIntegralNumber()) {
                sitemapResponses.put(CrawlEvidence.url(url.asString()), status.asInt());
            }
        }
        var scope = report.path("configuration").path("scope");
        var documents = sitemap.path("documents");
        var processed = new java.util.HashSet<String>();
        for (var document : documents) {
            if ("PROCESSED".equals(document.path("state").asString(""))
                    && document.path("url").isString()) {
                processed.add(document.path("url").asString());
            }
        }
        var completeInventory =
                documents.isArray()
                        && !processed.isEmpty()
                        && documents.values().stream()
                                .allMatch(
                                        document -> {
                                            String state = document.path("state").asString("");
                                            return "ABSENT".equals(state)
                                                    || ("PROCESSED".equals(state)
                                                            && document.path("detail").isNull());
                                        })
                        && !sitemap.path("discoveryIncomplete").asBoolean(true);
        var metadata = scope.path("metadataThresholds");
        com.crawlsight.model.MetadataThresholds thresholds;
        try {
            thresholds =
                    metadata.isMissingNode() || metadata.isNull()
                            ? com.crawlsight.model.MetadataThresholds.DEFAULT
                            : JSON.treeToValue(
                                    metadata, com.crawlsight.model.MetadataThresholds.class);
        } catch (JacksonException | IllegalArgumentException exception) {
            thresholds = null;
        }
        tools.jackson.databind.node.ObjectNode sitemapScope = null;
        if (sitemap.isObject() && scope instanceof tools.jackson.databind.node.ObjectNode object) {
            sitemapScope = object.deepCopy();
            sitemapScope.remove("metadataThresholds");
            sitemapScope.remove("architectureDepthThreshold");
        }
        return new AuditSnapshot(
                findings,
                new CrawlEvidence(coverage),
                startOrigin(report.path("startUrl")),
                sitemapScope,
                sitemapResponses,
                processed,
                completeInventory,
                thresholds,
                new ArchitectureEvidence(report.path("architecture"), scope));
    }

    boolean compatibleSitemap(AuditSnapshot other) {
        return sitemapScope != null
                && sitemapScope.isObject()
                && sitemapScope.equals(other.sitemapScope)
                && startOrigin != null
                && startOrigin.equals(other.startOrigin);
    }

    boolean verifiedSitemapEvidence(Finding finding) {
        Key key = finding.key();
        if (key.rule().equals("SITEMAP_INVALID_URL")) {
            return completeSitemapInventory && processedSitemaps.contains(key.source().toString());
        }
        if (key.rule().equals("SITEMAP_DUPLICATE_URL")) {
            return completeSitemapInventory
                    && processedSitemaps.contains(finding.evidence().path("sitemap").asString(""))
                    && processedSitemaps.contains(
                            finding.evidence().path("firstSitemap").asString(""));
        }
        Integer status = sitemapResponses.get(key.source());
        if (status == null) return false;
        return switch (key.rule()) {
            case "SITEMAP_URL_4XX", "SITEMAP_URL_5XX", "SITEMAP_URL_REDIRECT" -> true;
            case "SITEMAP_URL_NOINDEX", "SITEMAP_URL_CANONICAL_ELSEWHERE" ->
                    status >= 200 && status < 300;
            default -> false;
        };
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

    private static String target(JsonNode key) {
        String target = text(key, "target");
        if (target.isEmpty() || text(key, "rule").equals("INVALID_HREFLANG")) return target;
        return com.crawlsight.crawler.CrawlUrls.reportIdentity(target);
    }

    private static String qualifier(JsonNode key) {
        String value = text(key, "qualifier");
        return switch (text(key, "rule")) {
            case "HREFLANG_TARGET_NOINDEX",
                    "HREFLANG_CANONICAL_CONFLICT",
                    "HREFLANG_TARGET_ERROR",
                    "HREFLANG_RECIPROCITY" ->
                    value.toLowerCase(java.util.Locale.ROOT);
            default -> value;
        };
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
            return evidence.path("outcome").asString("").equals("UNVERIFIED")
                    || key.rule().equals("HREFLANG_RECIPROCITY")
                            && message.equals("target not verified");
        }
    }
}
