package com.crawlsight.api;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class ArchitectureResource {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ArchitectureResource() {}

    public static GraphPage page(byte[] report, int page, int size, String collection, String url) {
        return page(report, page, size, collection, url, "recorded");
    }

    public static GraphPage page(
            byte[] report, int page, int size, String collection, String url, String order) {
        if (!List.of("recorded", "occurrences", "source", "target").contains(order)
                || (!"recorded".equals(order) && "pages".equals(collection))
                || page < 0
                || size < 1
                || size > 50
                || !List.of("pages", "edges", "incoming", "outgoing").contains(collection)
                || (List.of("incoming", "outgoing").contains(collection)
                        && (url == null || url.isBlank()))
                || (url != null && url.length() > 1024)) {
            throw new ResponseStatusException(
                    BAD_REQUEST, "Invalid architecture page or URL filter.");
        }
        var graph = graph(report);
        var rows = graph.path(collection.equals("pages") ? "pages" : "edges");
        long offset = (long) page * size;
        var matches = new ArrayList<JsonNode>();
        for (var row : rows) {
            if (url == null || matches(row, collection, url)) matches.add(row);
        }
        switch (order) {
            case "occurrences" ->
                    matches.sort(
                            Comparator.comparingLong(
                                            (JsonNode row) -> row.path("occurrences").asLong())
                                    .reversed());
            case "source", "target" ->
                    matches.sort(Comparator.comparing(row -> row.path(order).asString()));
        }
        int count = matches.size();
        int start = (int) Math.min(offset, count);
        var items = matches.subList(start, Math.min(start + size, count));
        return new GraphPage(
                List.copyOf(items),
                page,
                size,
                count,
                count > offset + size,
                graph.path("depthDistribution"),
                graph.path("summary"),
                graph.path("truncated").asBoolean(),
                graph.path("incomplete").asBoolean());
    }

    private static boolean matches(JsonNode row, String collection, String url) {
        return switch (collection) {
            case "pages" -> url.equals(row.path("url").asString(""));
            case "incoming" ->
                    url.equals(row.path("target").asString(""))
                            && !url.equals(row.path("source").asString(""));
            case "outgoing" -> url.equals(row.path("source").asString(""));
            default ->
                    url.equals(row.path("source").asString(""))
                            || url.equals(row.path("target").asString(""));
        };
    }

    public static ResponseEntity<JsonNode> export(byte[] report) {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"architecture.json\"")
                .body(graph(report));
    }

    // Both stores return fresh bytes. Always check availability before consulting this
    // single-entry cache. Only the graph survives the request, never the full report.
    private static byte[] digest;
    private static JsonNode cached;

    private static synchronized JsonNode graph(byte[] report) {
        byte[] key;
        try {
            key = MessageDigest.getInstance("SHA-256").digest(report);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (Arrays.equals(key, digest)) return cached;
        JsonNode graph = JSON.reader().at("/architecture").readTree(report);
        if (graph == null || !graph.isObject()) {
            throw new ResponseStatusException(NOT_FOUND, "This report has no architecture data.");
        }
        cached = graph;
        digest = key;
        return graph;
    }

    public record GraphPage(
            List<JsonNode> items,
            int page,
            int size,
            int total,
            boolean hasMore,
            JsonNode depthDistribution,
            JsonNode summary,
            boolean truncated,
            boolean incomplete) {}
}
