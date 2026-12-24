package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.model.SeoFinding;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public final class Indexability implements SeoRule {
    public static final String NOINDEX = "NOINDEX";
    public static final String CONFLICT = "CONFLICTING_INDEXABILITY";

    private static final Set<String> PARAMETER_DIRECTIVES =
            Set.of("max-snippet", "max-image-preview", "max-video-preview", "unavailable_after");

    @Override
    public List<Descriptor> descriptors() {
        return List.of(
                new Descriptor(NOINDEX, SeoFinding.Category.ON_PAGE),
                new Descriptor(CONFLICT, SeoFinding.Category.ON_PAGE));
    }

    @Override
    public List<Finding> evaluate(List<AuditPage> pages) {
        List<Finding> findings = new ArrayList<>();
        for (var page : pages) {
            Cancellation.check();
            if (!page.successfulHtml()) continue;
            var meta = page.inspection().metaRobots();
            var headers = page.inspection().xRobotsTags();
            var directives = directives(meta, headers);
            if (directives.noindex()) findings.add(new Finding(NOINDEX, page.url(), meta, headers));
            if (directives.conflicting())
                findings.add(new Finding(CONFLICT, page.url(), meta, headers));
        }
        return findings;
    }

    public static Directives directives(List<String> meta, List<String> headers) {
        Set<String> effective = new HashSet<>();
        for (String value : meta) {
            String content = value.strip().toLowerCase(Locale.ROOT);
            if (content.startsWith("googlebot:"))
                content = content.substring("googlebot:".length());
            for (String part : content.split(",")) {
                Cancellation.check();
                add(effective, part.strip());
            }
        }
        for (String value : headers) {
            // A named crawler applies to subsequent comma-separated directives in this header only.
            boolean applies = true;
            for (String part : value.toLowerCase(Locale.ROOT).split(",")) {
                Cancellation.check();
                String token = part.strip();
                int colon = token.indexOf(':');
                if (colon >= 0) {
                    String prefix = token.substring(0, colon).strip();
                    if (!prefix.matches("[a-z0-9_-]+") || PARAMETER_DIRECTIVES.contains(prefix))
                        continue;
                    applies = prefix.equals("googlebot");
                    token = token.substring(colon + 1).strip();
                }
                if (applies) add(effective, token);
            }
        }
        boolean blocked = effective.contains("noindex");
        return new Directives(blocked, blocked && effective.contains("index"));
    }

    private static void add(Set<String> directives, String token) {
        switch (token) {
            case "index", "all" -> directives.add("index");
            case "noindex", "none" -> directives.add("noindex");
            default -> {}
        }
    }

    public record Directives(boolean noindex, boolean conflicting) {}

    public record Finding(
            String rule, URI source, List<String> metaRobots, List<String> xRobotsTags)
            implements SeoFinding {
        @Override
        public Key key() {
            return new Key(rule, source, "", "");
        }

        @Override
        public Classification classification() {
            return new Classification(
                    rule.equals(NOINDEX) ? Severity.INFO : Severity.MEDIUM, Category.ON_PAGE);
        }

        @Override
        public String message() {
            return rule.equals(NOINDEX)
                    ? "Noindex directive"
                    : "Conflicting indexability directives";
        }

        @Override
        public Map<String, ?> evidence() {
            return Map.of("metaRobots", metaRobots, "xRobotsTags", xRobotsTags);
        }
    }
}
