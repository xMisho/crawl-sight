package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.PageInspection.Hreflang;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

@Component
public final class HreflangDeclarations implements SeoRule {
    public static final String MISSING_SELF = "MISSING_HREFLANG_SELF_REFERENCE";
    public static final String CONFLICT = "CONFLICTING_HREFLANG";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(
                new Descriptor(MISSING_SELF, SeoFinding.Category.INTERNATIONAL_SEO),
                new Descriptor(CONFLICT, SeoFinding.Category.INTERNATIONAL_SEO));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        List<Finding> findings = new ArrayList<>();
        for (var page : pages) {
            Cancellation.check();
            if (!page.successfulHtml()) continue;
            URI source = CrawlUrls.normalize(page.url());
            var declarations = page.inspection().hreflang();
            if (missingSelfReference(source, declarations)) {
                findings.add(
                        new Finding(MISSING_SELF, source, "", Map.of("hreflang", declarations)));
            }
            for (var entry : destinationsByLanguage(declarations).entrySet()) {
                Cancellation.check();
                if (entry.getValue().size() > 1) {
                    findings.add(
                            new Finding(
                                    CONFLICT,
                                    source,
                                    entry.getKey(),
                                    Map.of(
                                            "language",
                                            entry.getKey(),
                                            "destinations",
                                            List.copyOf(entry.getValue()))));
                }
            }
        }
        return findings;
    }

    public static boolean missingSelfReference(URI source, List<Hreflang> declarations) {
        return !declarations.isEmpty()
                && declarations.stream()
                        .peek(declaration -> Cancellation.check())
                        .noneMatch(
                                declaration ->
                                        CrawlUrls.normalize(declaration.target()).equals(source));
    }

    public static Map<String, SortedSet<URI>> destinationsByLanguage(List<Hreflang> declarations) {
        Map<String, SortedSet<URI>> targets = new TreeMap<>();
        for (var declaration : declarations) {
            Cancellation.check();
            targets.computeIfAbsent(
                            declaration.language().toLowerCase(Locale.ROOT),
                            ignored -> new TreeSet<>())
                    .add(CrawlUrls.normalize(declaration.target()));
        }
        return targets;
    }

    public record Finding(String rule, URI source, String language, Map<String, ?> evidence)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule, source, "", language);
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.MEDIUM, Category.INTERNATIONAL_SEO);
        }

        @Override
        public String message() {
            return rule.equals(MISSING_SELF)
                    ? "Missing hreflang self-reference"
                    : "Conflicting hreflang declarations";
        }
    }
}
