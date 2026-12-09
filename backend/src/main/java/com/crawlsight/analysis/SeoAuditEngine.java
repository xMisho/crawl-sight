package com.crawlsight.analysis;

import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.SeoFinding;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

@Component
public class SeoAuditEngine {
    private static final Comparator<SeoFinding.Key> KEY_ORDER = Comparator
            .comparing(SeoFinding.Key::rule)
            .thenComparing(key -> key.source().toASCIIString())
            .thenComparing(SeoFinding.Key::target)
            .thenComparing(SeoFinding.Key::qualifier);

    private static final Comparator<SeoFinding> FINDING_ORDER = Comparator
            .comparing(SeoFinding::key, KEY_ORDER)
            .thenComparing(SeoFinding::message)
            .thenComparing(finding -> new TreeMap<>(finding.evidence()).toString());

    private final List<SeoRule> rules;

    public SeoAuditEngine(List<SeoRule> rules) {
        this.rules = List.copyOf(rules);
    }

    public List<SeoFinding> audit(CrawlResult crawl) {
        List<AuditPage> pages = crawl.entries().stream()
                .filter(entry -> entry.page() != null)
                .map(entry -> new AuditPage(entry.url(), entry.page()))
                .toList();
        return rules.stream()
                .<SeoFinding>flatMap(rule -> rule.evaluate(pages).stream())
                .sorted(FINDING_ORDER)
                .toList();
    }
}
