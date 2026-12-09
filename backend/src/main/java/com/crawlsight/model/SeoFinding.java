package com.crawlsight.model;

import java.net.URI;
import java.util.Map;

public interface SeoFinding {
    URI source();

    Key key();

    String message();

    default Map<String, ?> evidence() {
        return Map.of();
    }

    /**
     * Identifies a finding across crawls independently of its current outcome or HTTP status.
     */
    record Key(String rule, URI source, String target, String qualifier) {}
}
