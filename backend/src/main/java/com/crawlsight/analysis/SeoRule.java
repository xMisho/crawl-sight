package com.crawlsight.analysis;

import com.crawlsight.model.SeoFinding;

import java.util.List;

@FunctionalInterface
public interface SeoRule {
    List<? extends SeoFinding> evaluate(List<AuditPage> pages);

    default List<Descriptor> descriptors() {
        return List.of();
    }

    record Descriptor(String id, SeoFinding.Category category) {}
}
