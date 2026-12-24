package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class OnPageElements implements SeoRule {
    public static final String MISSING_META_DESCRIPTION = "MISSING_META_DESCRIPTION";
    public static final String DUPLICATE_META_DESCRIPTION = "DUPLICATE_META_DESCRIPTION";
    public static final String MISSING_H1 = "MISSING_H1";
    public static final String MULTIPLE_H1 = "MULTIPLE_H1";
    public static final String MISSING_CANONICAL = "MISSING_CANONICAL";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(
                new Descriptor(MISSING_META_DESCRIPTION, SeoFinding.Category.ON_PAGE),
                new Descriptor(DUPLICATE_META_DESCRIPTION, SeoFinding.Category.ON_PAGE),
                new Descriptor(MISSING_H1, SeoFinding.Category.ON_PAGE),
                new Descriptor(MULTIPLE_H1, SeoFinding.Category.ON_PAGE),
                new Descriptor(MISSING_CANONICAL, SeoFinding.Category.ON_PAGE));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        List<Finding> findings =
                new ArrayList<>(
                        DuplicateText.groups(
                                pages,
                                page -> page.inspection().metaDescription(),
                                (origin, description, urls) ->
                                        new Finding(
                                                DUPLICATE_META_DESCRIPTION,
                                                origin,
                                                description,
                                                "Duplicate meta descriptions",
                                                Map.of("description", description, "urls", urls))));
        for (AuditPage page : pages) {
            Cancellation.check();
            if (!page.successfulHtml()) continue;
            var inspection = page.inspection();
            var h1s = inspection.h1Headings();
            if (inspection.metaDescription().isBlank()) {
                findings.add(
                        new Finding(
                                MISSING_META_DESCRIPTION,
                                page.url(),
                                "",
                                "Missing meta description",
                                Map.of("metaDescription", inspection.metaDescription())));
            }
            if (h1s.isEmpty()) {
                findings.add(
                        new Finding(
                                MISSING_H1,
                                page.url(),
                                "",
                                "Missing H1 heading",
                                Map.of("h1Headings", h1s)));
            } else if (h1s.size() > 1) {
                findings.add(
                        new Finding(
                                MULTIPLE_H1,
                                page.url(),
                                "",
                                "Multiple H1 headings",
                                Map.of("h1Headings", h1s)));
            }
            if (inspection.canonicalDeclarations().isEmpty()) {
                findings.add(
                        new Finding(
                                MISSING_CANONICAL,
                                page.url(),
                                "",
                                "Missing canonical tag",
                                Map.of(
                                        "canonicalDeclarations",
                                        inspection.canonicalDeclarations())));
            }
        }
        return List.copyOf(findings);
    }

    public record Finding(
            String rule, URI source, String qualifier, String message, Map<String, ?> evidence)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule, source, "", qualifier);
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.LOW, Category.ON_PAGE);
        }
    }
}
