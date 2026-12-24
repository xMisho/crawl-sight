package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Map;

@Component
public class ConflictingCanonicals implements SeoRule {
    public static final String RULE_ID = "CONFLICTING_CANONICALS";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(new Descriptor(RULE_ID, SeoFinding.Category.ON_PAGE));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        return pages.stream()
                .peek(page -> Cancellation.check())
                .filter(AuditPage::successfulHtml)
                .map(page -> new Finding(page.url(), page.inspection().canonicalDestinations()))
                .filter(finding -> finding.destinations().size() > 1)
                .toList();
    }

    public record Finding(URI source, List<String> destinations) implements SeoFinding {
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
            return "Conflicting canonical URLs";
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of("destinations", destinations);
        }
    }
}
