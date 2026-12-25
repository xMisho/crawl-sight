package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public final class BrokenLinks implements SeoRule {
    public static final String RULE_ID = "BROKEN_INTERNAL_LINK";

    @Override
    public List<Descriptor> descriptors() {
        return List.of(new Descriptor(RULE_ID, SeoFinding.Category.INTERNAL_LINKS));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        Map<URI, Integer> brokenTargets = new HashMap<>();
        for (AuditPage entry : pages) {
            Cancellation.check();
            if (entry.inspection().statusCode() == 404 || entry.inspection().statusCode() == 410) {
                brokenTargets.put(
                        CrawlUrls.normalize(entry.url()), entry.inspection().statusCode());
            }
        }

        List<Finding> findings = new ArrayList<>();
        for (AuditPage entry : pages) {
            Cancellation.check();
            if (!entry.successfulHtml()) {
                continue;
            }

            Set<URI> targets = new LinkedHashSet<>();
            for (String link : entry.inspection().internalLinks()) {
                Cancellation.check();
                URI target = CrawlUrls.normalize(URI.create(link));
                if (brokenTargets.containsKey(target)) {
                    targets.add(target);
                }
            }
            for (URI target : targets) {
                Cancellation.check();
                findings.add(new Finding(entry.url(), target, brokenTargets.get(target)));
            }
        }
        return List.copyOf(findings);
    }

    public record Finding(URI source, URI target, int statusCode) implements SeoFinding {
        @Override
        public Key key() {
            return new Key(RULE_ID, source, target.toASCIIString(), "");
        }

        @Override
        public Classification classification() {
            return new Classification(Severity.MEDIUM, Category.INTERNAL_LINKS);
        }

        @Override
        public String message() {
            return "Broken internal link";
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of("statusCode", statusCode);
        }
    }
}
