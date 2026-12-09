package com.crawlsight.model;

import java.net.URI;

public interface SeoFinding {
    URI source();

    Key key();

    String message();

    /**
     * Identifies a finding across crawls independently of its current outcome or HTTP status.
     */
    record Key(String rule, URI source, String target, String qualifier) {}
}
