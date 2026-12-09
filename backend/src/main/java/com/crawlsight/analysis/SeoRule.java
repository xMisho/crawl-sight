package com.crawlsight.analysis;

import com.crawlsight.model.SeoFinding;

import java.util.List;

@FunctionalInterface
public interface SeoRule {
    List<? extends SeoFinding> evaluate(List<AuditPage> pages);
}
