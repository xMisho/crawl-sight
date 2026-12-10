package com.crawlsight.analysis;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.SeoFinding;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

@Component
public class DuplicatePageTitles implements SeoRule {
    public static final String RULE_ID = "DUPLICATE_PAGE_TITLE";

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        var groups = new TreeMap<URI, Map<String, TreeSet<URI>>>();
        for (AuditPage page : pages) {
            String title = page.inspection().title();
            if (page.successfulHtml() && !title.isBlank()) {
                URI url = CrawlUrls.normalize(page.url());
                groups.computeIfAbsent(url.resolve("/"), origin -> new TreeMap<>())
                        .computeIfAbsent(title, value -> new TreeSet<>())
                        .add(url);
            }
        }
        return groups.entrySet().stream()
                .flatMap(group -> group.getValue().entrySet().stream()
                        .filter(entry -> entry.getValue().size() > 1)
                        .map(entry -> new Finding(group.getKey(), entry.getKey(), List.copyOf(entry.getValue()))))
                .toList();
    }

    public record Finding(URI source, String title, List<URI> urls) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(RULE_ID, source, "", title);
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.MEDIUM, Category.ON_PAGE);
        }

        @Override
        public String message() {
            return "Duplicate page title: " + title;
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of("title", title, "urls", urls);
        }
    }
}
