package com.crawlsight.compare;

import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.JsonNode;

@FunctionalInterface
public interface ResolutionVerifier {
    boolean confirmsResolution(PriorFinding finding, CrawlEvidence after);

    record PriorFinding(Key key, JsonNode evidence) {}
}
