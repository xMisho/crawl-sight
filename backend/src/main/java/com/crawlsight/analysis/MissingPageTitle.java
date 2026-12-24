package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

@Component
public class MissingPageTitle implements SeoRule {
    public static final String RULE_ID = "MISSING_PAGE_TITLE";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(new Descriptor(RULE_ID, SeoFinding.Category.ON_PAGE));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        return pages.stream()
                .peek(page -> Cancellation.check())
                .filter(AuditPage::successfulHtml)
                .filter(page -> page.inspection().title().isBlank())
                .map(page -> new Finding(page.url()))
                .toList();
    }

    public record Finding(URI source) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(RULE_ID, source, "", "");
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.MEDIUM, Category.ON_PAGE);
        }

        @Override
        public String message() {
            return "Missing page title";
        }
    }
}
