package com.crawlsight.compare;

import static com.crawlsight.crawler.CrawlUrls.reportIdentity;

import com.crawlsight.Cancellation;
import com.crawlsight.analysis.ArchitectureAudit.Rule;
import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class ArchitectureEvidence {
    private static final Map<String, Rule> RULES =
            Arrays.stream(Rule.values())
                    .collect(Collectors.toUnmodifiableMap(Rule::name, Function.identity()));

    private final JsonNode graph;
    private final JsonNode scope;
    private final Map<String, JsonNode> pages = new HashMap<>();
    private final Map<Edge, JsonNode> links = new HashMap<>();

    ArchitectureEvidence(JsonNode graph, JsonNode scope) {
        this.graph = graph;
        this.scope = scope;
        for (var page : graph.path("pages")) {
            Cancellation.check();
            pages.put(reportIdentity(page.path("url").asString("")), page);
        }
        for (var edge : graph.path("edges")) {
            Cancellation.check();
            links.put(
                    new Edge(
                            reportIdentity(edge.path("source").asString("")),
                            reportIdentity(edge.path("target").asString(""))),
                    edge);
        }
    }

    static Rule rule(String name) {
        return RULES.get(name);
    }

    boolean compatible(ArchitectureEvidence other) {
        return available()
                && other.available()
                && seeds().equals(other.seeds())
                && graph.path("depthThreshold").equals(other.graph.path("depthThreshold"))
                && scope.equals(other.scope);
    }

    boolean verifies(Rule rule, Key key) {
        if (!available()) return false;
        var source = pages.get(key.source().toString());
        if (source == null || !source.path("inspected").asBoolean(false)) return false;
        var edge = links.get(new Edge(key.source().toString(), key.target()));
        return switch (rule) {
            case POTENTIAL_ORPHAN_PAGE -> source.path("incomingPages").asInt(0) > 0;
            case EXCESSIVE_CRAWL_DEPTH ->
                    source.path("depth").isIntegralNumber()
                            && source.path("depth").asInt() <= graph.path("depthThreshold").asInt();
            case FEW_INCOMING_INTERNAL_LINKS -> source.path("incomingPages").asInt(0) > 1;
            case EMPTY_INTERNAL_LINK_ANCHOR ->
                    !graph.path("truncated").asBoolean(true)
                            && (edge == null || edge.path("emptyOccurrences").asLong(-1) == 0);
            case INTERNAL_LINKING_OPPORTUNITY -> edge != null;
        };
    }

    JsonNode observation(Key key) {
        if (!available() || rule(key.rule()) == null) return null;
        var source = pages.get(key.source().toString());
        var target = pages.get(key.target());
        var edge = links.get(new Edge(key.source().toString(), key.target()));
        if (source == null && target == null && edge == null) return null;
        var evidence = tools.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if (source != null) evidence.set("source", source);
        if (target != null) evidence.set("target", target);
        if (edge != null) evidence.set("edge", edge);
        evidence.set("incomplete", graph.path("incomplete"));
        evidence.set("truncated", graph.path("truncated"));
        evidence.set("depthThreshold", graph.path("depthThreshold"));
        return evidence;
    }

    private java.util.List<String> seeds() {
        return graph.path("seeds").values().stream()
                .map(seed -> reportIdentity(seed.asString("")))
                .toList();
    }

    private boolean available() {
        return graph.path("pages").isArray()
                && graph.path("edges").isArray()
                && graph.path("depthThreshold").isIntegralNumber()
                && graph.path("seeds").isArray();
    }

    private record Edge(String source, String target) {}
}
