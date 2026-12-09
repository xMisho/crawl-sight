package com.crawlsight.analysis;

import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.model.SeoFinding;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SeoAuditEngine {
    private final List<SeoRule> rules;

    public SeoAuditEngine(List<SeoRule> rules) {
        this.rules = List.copyOf(rules);
    }

    public List<SeoFinding> audit(CrawlResult crawl) {
        List<AuditPage> pages = crawl.entries().stream()
                .filter(entry -> entry.page() != null)
                .map(entry -> new AuditPage(entry.url(), entry.page()))
                .toList();
        return rules.stream().<SeoFinding>flatMap(rule -> rule.evaluate(pages).stream()).toList();
    }
}
