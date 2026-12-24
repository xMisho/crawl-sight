package com.crawlsight.analysis;

import static com.crawlsight.model.SeoFinding.Severity.*;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.LinkArchitecture;
import com.crawlsight.model.SeoFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class ArchitectureAudit {
    private ArchitectureAudit() {}

    public enum Rule {
        POTENTIAL_ORPHAN_PAGE(
                MEDIUM,
                "Potential orphan page",
                "Add a contextual link from a relevant, reachable page, then recrawl."),
        EXCESSIVE_CRAWL_DEPTH(
                LOW,
                "Excessive crawl depth",
                "Link to this page from a relevant page closer to a crawl seed."),
        FEW_INCOMING_INTERNAL_LINKS(
                INFO,
                "Few incoming internal links",
                "Add contextual links from other relevant pages where useful."),
        EMPTY_INTERNAL_LINK_ANCHOR(
                LOW,
                "Empty internal link anchor",
                "Give the link descriptive text or an accessible name."),
        INTERNAL_LINKING_OPPORTUNITY(
                INFO,
                "Internal linking opportunity",
                "Consider adding a direct contextual link where it makes sense.");

        private final SeoFinding.Classification classification;
        private final String label;
        private final String recommendation;

        Rule(SeoFinding.Severity severity, String label, String recommendation) {
            this.classification =
                    new SeoFinding.Classification(severity, SeoFinding.Category.INTERNAL_LINKS);
            this.label = label;
            this.recommendation = recommendation;
        }

        public SeoRule.Descriptor descriptor() {
            return new SeoRule.Descriptor(name(), classification.category());
        }
    }

    static List<SeoFinding> evaluate(LinkArchitecture graph) {
        if (graph == null) return List.of();
        var findings = new ArrayList<SeoFinding>();
        var pages = new HashMap<URI, LinkArchitecture.Page>();
        var outgoing = new HashMap<URI, List<URI>>();
        var targets = new HashMap<URI, HashSet<URI>>();
        for (var page : graph.pages()) {
            Cancellation.check();
            pages.put(page.url(), page);
            if ("POTENTIAL_ORPHAN".equals(page.orphanAssessment())) {
                findings.add(
                        finding(
                                Rule.POTENTIAL_ORPHAN_PAGE,
                                page.url(),
                                null,
                                Map.of("incomingPages", 0, "listedInSitemap", true)));
            }
            if (graph.incomplete()
                    || !page.inspected()
                    || page.depth() == null
                    || page.depth() == 0) continue;
            if (page.depth() > graph.depthThreshold()) {
                findings.add(
                        finding(
                                Rule.EXCESSIVE_CRAWL_DEPTH,
                                page.url(),
                                null,
                                Map.of(
                                        "depth",
                                        page.depth(),
                                        "threshold",
                                        graph.depthThreshold())));
            }
            if (page.incomingPages() == 1) {
                findings.add(
                        finding(
                                Rule.FEW_INCOMING_INTERNAL_LINKS,
                                page.url(),
                                null,
                                Map.of(
                                        "incomingPages",
                                        page.incomingPages(),
                                        "incomingOccurrences",
                                        page.incomingOccurrences())));
            }
        }
        for (var edge : graph.edges()) {
            Cancellation.check();
            if (edge.emptyOccurrences() > 0) {
                findings.add(
                        finding(
                                Rule.EMPTY_INTERNAL_LINK_ANCHOR,
                                edge.source(),
                                edge.target(),
                                Map.of(
                                        "emptyOccurrences",
                                        edge.emptyOccurrences(),
                                        "occurrences",
                                        edge.occurrences(),
                                        "anchors",
                                        edge.anchors())));
            }
            outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
            targets.computeIfAbsent(edge.source(), key -> new HashSet<>()).add(edge.target());
        }
        if (!graph.incomplete()) {
            var suggested = new HashSet<URI>();
            for (var edge : graph.edges()) {
                Cancellation.check();
                var source = pages.get(edge.source());
                if (source.depth() == null) continue;
                for (URI target : outgoing.getOrDefault(edge.target(), List.of())) {
                    Cancellation.check();
                    var destination = pages.get(target);
                    if (destination.inspected()
                            && destination.depth() != null
                            && destination.depth() > graph.depthThreshold()
                            && destination.depth() == source.depth() + 2
                            && !targets.get(edge.source()).contains(target)
                            && suggested.add(target)) {
                        findings.add(
                                finding(
                                        Rule.INTERNAL_LINKING_OPPORTUNITY,
                                        edge.source(),
                                        target,
                                        Map.of(
                                                "via",
                                                edge.target(),
                                                "targetDepth",
                                                destination.depth())));
                    }
                }
            }
        }
        return findings;
    }

    private static SeoFinding finding(Rule rule, URI source, URI target, Map<String, ?> evidence) {
        return new Finding(
                source,
                new SeoFinding.Key(
                        rule.name(), source, target == null ? "" : target.toString(), ""),
                rule.label + ". " + rule.recommendation,
                rule.classification,
                evidence);
    }

    private record Finding(
            URI source,
            SeoFinding.Key key,
            String message,
            SeoFinding.Classification classification,
            Map<String, ?> evidence)
            implements SeoFinding {}
}
