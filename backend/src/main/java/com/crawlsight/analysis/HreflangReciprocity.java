package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class HreflangReciprocity implements SeoRule {
    public static final String RECIPROCITY = "HREFLANG_RECIPROCITY";
    public static final String INVALID_DECLARATION = "INVALID_HREFLANG";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(
                new Descriptor(RECIPROCITY, SeoFinding.Category.INTERNATIONAL_SEO),
                new Descriptor(INVALID_DECLARATION, SeoFinding.Category.INTERNATIONAL_SEO));
    }

    @Override
    public List<SeoFinding> evaluate(List<AuditPage> pages) {
        List<SeoFinding> findings = new ArrayList<>(analyze(pages));
        findings.addAll(invalidDeclarations(pages));
        return List.copyOf(findings);
    }

    private List<Finding> analyze(List<AuditPage> pages) {
        Map<URI, List<PageInspection.Hreflang>> declarations = new LinkedHashMap<>();
        Map<URI, Set<URI>> targetsByPage = new HashMap<>();
        for (AuditPage entry : pages) {
            Cancellation.check();
            PageInspection page = entry.inspection();
            if (!entry.successfulHtml()) {
                continue;
            }
            URI source = CrawlUrls.normalize(entry.url());
            declarations.put(source, page.hreflang());
            Set<URI> targets = new HashSet<>();
            for (var alternate : page.hreflang()) {
                Cancellation.check();
                targets.add(CrawlUrls.normalize(alternate.target()));
            }
            targetsByPage.put(source, targets);
        }

        List<Finding> findings = new ArrayList<>();
        for (var entry : declarations.entrySet()) {
            Cancellation.check();
            URI source = entry.getKey();
            var seen = new HashSet<PageInspection.Hreflang>();
            for (var alternate : entry.getValue()) {
                Cancellation.check();
                URI target = CrawlUrls.normalize(alternate.target());
                if (!seen.add(
                        new PageInspection.Hreflang(
                                alternate.language().toLowerCase(Locale.ROOT), target))) continue;
                Set<URI> returnTargets = targetsByPage.get(target);
                if (returnTargets == null) {
                    findings.add(
                            new Finding(Outcome.UNVERIFIED, source, target, alternate.language()));
                } else if (!returnTargets.contains(source)) {
                    findings.add(
                            new Finding(
                                    Outcome.MISSING_RETURN_LINK,
                                    source,
                                    target,
                                    alternate.language()));
                }
            }
        }
        return List.copyOf(findings);
    }

    private List<InvalidDeclaration> invalidDeclarations(List<AuditPage> pages) {
        List<InvalidDeclaration> findings = new ArrayList<>();
        for (AuditPage entry : pages) {
            Cancellation.check();
            var page = entry.inspection();
            if (entry.successfulHtml()) {
                for (var declaration : page.invalidHreflang()) {
                    Cancellation.check();
                    findings.add(new InvalidDeclaration(entry.url(), declaration));
                }
            }
        }
        return List.copyOf(findings);
    }

    public record InvalidDeclaration(URI source, PageInspection.InvalidHreflang declaration)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(INVALID_DECLARATION, source, declaration.href(), declaration.language());
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.MEDIUM, Category.INTERNATIONAL_SEO);
        }

        @Override
        public String message() {
            return declaration.reason();
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of(
                    "language",
                    declaration.language(),
                    "href",
                    declaration.href(),
                    "reason",
                    declaration.reason());
        }
    }

    public record Finding(Outcome outcome, URI source, URI target, String language)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(
                    RECIPROCITY, source, target.toASCIIString(), language.toLowerCase(Locale.ROOT));
        }

        @Override
        public Classification classification() {
            return new Classification(
                    outcome == Outcome.UNVERIFIED ? Severity.INFO : Severity.MEDIUM,
                    Category.INTERNATIONAL_SEO);
        }

        @Override
        public String message() {
            return outcome.label();
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of("outcome", outcome.name(), "language", language);
        }
    }

    public enum Outcome {
        MISSING_RETURN_LINK("missing return link"),
        UNVERIFIED("target not verified");

        private final String label;

        Outcome(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}
