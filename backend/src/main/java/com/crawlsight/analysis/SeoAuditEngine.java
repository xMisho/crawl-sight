package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

@Component
public class SeoAuditEngine {
    private static final Comparator<SeoFinding.Key> KEY_ORDER =
            Comparator.comparing(SeoFinding.Key::rule)
                    .thenComparing(key -> key.source().toASCIIString())
                    .thenComparing(SeoFinding.Key::target)
                    .thenComparing(SeoFinding.Key::qualifier);

    private static final Comparator<SeoFinding> FINDING_ORDER =
            Comparator.comparing(SeoFinding::key, KEY_ORDER)
                    .thenComparing(SeoFinding::message)
                    .thenComparing(finding -> new TreeMap<>(finding.evidence()).toString());

    private final List<SeoRule> rules;
    private final AdvancedAudit advanced;

    public SeoAuditEngine(List<SeoRule> rules) {
        this(rules, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SeoAuditEngine(List<SeoRule> rules, AdvancedAudit advanced) {
        this.rules = List.copyOf(rules);
        this.advanced = advanced;
    }

    public List<SeoRule.Descriptor> catalogue() {
        return java.util.stream.Stream.concat(
                        rules.stream().flatMap(rule -> rule.descriptors().stream()),
                        java.util.stream.Stream.concat(
                                java.util.Arrays.stream(SitemapAudit.Rule.values())
                                        .map(SitemapAudit.Rule::descriptor),
                                advanced == null
                                        ? java.util.stream.Stream.empty()
                                        : java.util.stream.Stream.concat(
                                                java.util.Arrays.stream(AdvancedAudit.Rule.values())
                                                        .map(AdvancedAudit.Rule::descriptor),
                                                java.util.Arrays.stream(
                                                                ArchitectureAudit.Rule.values())
                                                        .map(ArchitectureAudit.Rule::descriptor))))
                .distinct()
                .sorted(Comparator.comparing(SeoRule.Descriptor::id))
                .toList();
    }

    public List<SeoFinding> audit(CrawlResult crawl) {
        return audit(crawl, com.crawlsight.crawler.CrawlScope.DEFAULT);
    }

    public List<SeoFinding> audit(CrawlResult crawl, com.crawlsight.crawler.CrawlScope scope) {
        Cancellation.check();
        List<AuditPage> pages =
                crawl.entries().stream()
                        .peek(entry -> Cancellation.check())
                        .filter(entry -> entry.page() != null)
                        .map(entry -> new AuditPage(CrawlUrls.normalize(entry.url()), entry.page()))
                        .toList();
        var pageFindings =
                rules.stream()
                        .peek(rule -> Cancellation.check())
                        .<SeoFinding>flatMap(rule -> rule.evaluate(pages).stream());
        var existing =
                java.util.stream.Stream.concat(
                        pageFindings,
                        java.util.stream.Stream.concat(
                                SitemapAudit.evaluate(crawl).stream(),
                                advanced == null
                                        ? java.util.stream.Stream.empty()
                                        : advanced.evaluate(crawl, scope).stream()));
        var seen = new java.util.HashSet<SeoFinding.Key>();
        var findings =
                java.util.stream.Stream.concat(
                                existing,
                                advanced == null
                                        ? java.util.stream.Stream.empty()
                                        : ArchitectureAudit.evaluate(crawl.architecture()).stream())
                        .peek(finding -> Cancellation.check())
                        .sorted(
                                (left, right) -> {
                                    Cancellation.check();
                                    return FINDING_ORDER.compare(left, right);
                                })
                        // Break ties by evidence before retaining one finding per historical key.
                        .filter(finding -> seen.add(finding.key()))
                        .toList();
        Cancellation.check();
        return findings;
    }
}
