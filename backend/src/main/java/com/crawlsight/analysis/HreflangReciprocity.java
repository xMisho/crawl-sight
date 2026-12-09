package com.crawlsight.analysis;

import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class HreflangReciprocity {
    public List<Finding> analyze(SiteCrawler.CrawlResult crawl) {
        Map<URI, List<PageInspection.Hreflang>> declarations = new LinkedHashMap<>();
        Map<URI, Set<URI>> targetsByPage = new HashMap<>();
        for (var entry : crawl.entries()) {
            PageInspection page = entry.page();
            if (page == null || !page.html() || page.statusCode() < 200 || page.statusCode() >= 300) {
                continue;
            }
            URI source = CrawlUrls.normalize(entry.url());
            declarations.put(source, page.hreflang());
            Set<URI> targets = new HashSet<>();
            for (var alternate : page.hreflang()) {
                targets.add(CrawlUrls.normalize(alternate.target()));
            }
            targetsByPage.put(source, targets);
        }

        List<Finding> findings = new ArrayList<>();
        for (var entry : declarations.entrySet()) {
            URI source = entry.getKey();
            for (var alternate : entry.getValue()) {
                URI target = CrawlUrls.normalize(alternate.target());
                Set<URI> returnTargets = targetsByPage.get(target);
                if (returnTargets == null) {
                    findings.add(new Finding(Outcome.UNVERIFIED, source, target, alternate.language()));
                } else if (!returnTargets.contains(source)) {
                    findings.add(new Finding(Outcome.MISSING_RETURN_LINK, source, target, alternate.language()));
                }
            }
        }
        return List.copyOf(findings);
    }

    public List<InvalidDeclaration> invalidDeclarations(SiteCrawler.CrawlResult crawl) {
        List<InvalidDeclaration> findings = new ArrayList<>();
        for (var entry : crawl.entries()) {
            var page = entry.page();
            if (page != null && page.html() && page.statusCode() >= 200 && page.statusCode() < 300) {
                for (var declaration : page.invalidHreflang()) {
                    findings.add(new InvalidDeclaration(entry.url(), declaration));
                }
            }
        }
        return List.copyOf(findings);
    }

    public record InvalidDeclaration(URI source, PageInspection.InvalidHreflang declaration) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(Rule.INVALID_HREFLANG, source, declaration.href(), declaration.language());
        }
    }

    public record Finding(Outcome outcome, URI source, URI target, String language) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(Rule.HREFLANG_RECIPROCITY, source, target.toASCIIString(),
                    language.toLowerCase(Locale.ROOT));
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
