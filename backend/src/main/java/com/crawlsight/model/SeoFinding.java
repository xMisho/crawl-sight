package com.crawlsight.model;

import java.net.URI;

public interface SeoFinding {
    URI source();

    Key key();

    enum Rule {
        BROKEN_INTERNAL_LINK,
        HREFLANG_RECIPROCITY,
        INVALID_HREFLANG
    }

    /**
     * Identifies a finding across crawls independently of its current outcome or HTTP status.
     */
    record Key(Rule rule, URI source, String target, String qualifier) {}
}
