package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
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

    public List<SeoRule.Descriptor> catalogue() {
        return java.util.stream.Stream.concat(rules.stream().flatMap(rule -> rule.descriptors().stream()),
                        java.util.Arrays.stream(SitemapAudit.Rule.values()).map(SitemapAudit.Rule::descriptor)).distinct()
                .sorted(Comparator.comparing(SeoRule.Descriptor::id)).toList();
    }

    public List<SeoFinding> audit(CrawlResult crawl) {
        Cancellation.check();
        List<AuditPage> pages = crawl.entries().stream()
                .peek(entry -> Cancellation.check())
                .filter(entry -> entry.page() != null)
                .map(entry -> new AuditPage(entry.url(), entry.page()))
                .toList();
        var pageFindings = rules.stream()
                .peek(rule -> Cancellation.check())
                .<SeoFinding>flatMap(rule -> rule.evaluate(pages).stream());
        var findings = java.util.stream.Stream.concat(pageFindings, SitemapAudit.evaluate(crawl).stream())
                .peek(finding -> Cancellation.check())
                .sorted((left, right) -> {
                    Cancellation.check();
                    return FINDING_ORDER.compare(left, right);
                })
                .toList();
        Cancellation.check();
        return findings;
    }
}
