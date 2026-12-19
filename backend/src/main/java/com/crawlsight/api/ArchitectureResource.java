package com.crawlsight.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

public final class ArchitectureResource {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ArchitectureResource() {}

    public static GraphPage page(byte[] report, int page, int size, String collection, String url) {
        if (page < 0 || size < 1 || size > 50 || !List.of("pages", "edges", "incoming", "outgoing").contains(collection)
                || (List.of("incoming", "outgoing").contains(collection) && (url == null || url.isBlank()))
                || (url != null && url.length() > 1024)) {
            throw new ResponseStatusException(BAD_REQUEST, "Invalid architecture page or URL filter.");
        }
        var graph = graph(report);
        var rows = graph.path(collection.equals("pages") ? "pages" : "edges");
        long offset = (long) page * size;
        int count = 0;
        var items = new ArrayList<JsonNode>(size);
        for (var row : rows) {
            if (url != null && !matches(row, collection, url)) continue;
            if (count >= offset && items.size() < size) items.add(row);
            count++;
        }
        return new GraphPage(List.copyOf(items), page, size, count, count > offset + size,
                graph.path("depthDistribution"), graph.path("summary"), graph.path("truncated").asBoolean(),
                graph.path("incomplete").asBoolean());
    }

    private static boolean matches(JsonNode row, String collection, String url) {
        return switch (collection) {
            case "pages" -> url.equals(row.path("url").asString(""));
            case "incoming" -> url.equals(row.path("target").asString(""))
                    && !url.equals(row.path("source").asString(""));
            case "outgoing" -> url.equals(row.path("source").asString(""));
            default -> url.equals(row.path("source").asString("")) || url.equals(row.path("target").asString(""));
        };
    }

    public static ResponseEntity<JsonNode> export(byte[] report) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"architecture.json\"")
                .body(graph(report));
    }

    private static JsonNode graph(byte[] report) {
        var graph = JSON.readTree(report).path("architecture");
        if (!graph.isObject()) throw new ResponseStatusException(NOT_FOUND, "This report has no architecture data.");
        return graph;
    }

    public record GraphPage(List<JsonNode> items, int page, int size, int total, boolean hasMore,
                            JsonNode depthDistribution, JsonNode summary, boolean truncated, boolean incomplete) {}
}
