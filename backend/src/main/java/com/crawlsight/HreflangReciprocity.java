package com.crawlsight;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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

    public record Finding(Outcome outcome, URI source, URI target, String language) {}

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
