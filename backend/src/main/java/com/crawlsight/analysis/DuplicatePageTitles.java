package com.crawlsight.analysis;

import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Map;

@Component
public class DuplicatePageTitles implements SeoRule {
    public static final String RULE_ID = "DUPLICATE_PAGE_TITLE";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(new Descriptor(RULE_ID, SeoFinding.Category.ON_PAGE));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        return DuplicateText.groups(pages, page -> page.inspection().title(), Finding::new);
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
