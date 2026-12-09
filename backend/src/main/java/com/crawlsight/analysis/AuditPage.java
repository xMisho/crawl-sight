package com.crawlsight.analysis;

import com.crawlsight.model.PageInspection;

import java.net.URI;

public record AuditPage(URI url, PageInspection inspection) {
    public boolean successfulHtml() {
        return inspection.html() && inspection.statusCode() >= 200 && inspection.statusCode() < 300;
    }
}
