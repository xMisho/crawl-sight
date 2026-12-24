package com.crawlsight.model;

import java.net.URI;
import java.util.Map;

public interface SeoFinding {
    URI source();

    Key key();

    String message();

    Classification classification();

    enum Severity {
        INFO,
        LOW,
        MEDIUM,
        HIGH
    }

    enum Category {
        INTERNAL_LINKS,
        INTERNATIONAL_SEO,
        ON_PAGE
    }

    record Classification(Severity severity, Category category) {}

    default Map<String, ?> evidence() {
        return Map.of();
    }

    /** Identifies a finding across crawls independently of its current outcome or HTTP status. */
    record Key(String rule, URI source, String target, String qualifier) {}
}
