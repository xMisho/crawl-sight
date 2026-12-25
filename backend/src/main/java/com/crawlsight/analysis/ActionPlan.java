package com.crawlsight.analysis;

import static com.crawlsight.analysis.IssuePriority.Population.*;

import com.crawlsight.analysis.IssuePriority.Level;
import com.crawlsight.analysis.IssuePriority.Population;
import com.crawlsight.analysis.IssuePriority.Rule;
import com.crawlsight.crawler.CrawlUrls;
import com.crawlsight.model.SeoFinding.Severity;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Small schema-v1 projection. Skip edges, link arrays, qualifiers and unrelated evidence. */
public record ActionPlan(List<Issue> issues, List<String> limitations) {
    private static final JsonMapper JSON =
            JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public record Issue(
            Rule rule,
            String category,
            Severity severity,
            List<Severity> severities,
            Level baseline,
            Level priority,
            int findingCount,
            int unverifiedCount,
            int affectedCount,
            Integer eligibleCount,
            Double affectedPercent,
            String population,
            boolean groupedUrls,
            int sampleIndex,
            String sampleMessage,
            List<String> limitations,
            String rationale) {}

    record Report(
            Coverage coverage,
            List<Finding> findings,
            Sitemap sitemap,
            Graph architecture,
            tools.jackson.databind.JsonNode configuration,
            String startUrl) {}

    record Coverage(
            List<Page> urls,
            Integer discoveredUrls,
            Boolean queueTruncated,
            Boolean discoveryTruncated,
            String robotsError) {}

    record Page(String url, String state, Integer statusCode, Html html, List<String> xRobotsTags) {
        Page {
            url = CrawlUrls.reportIdentity(url);
        }
    }

    record Html(
            List<String> metaRobots,
            List<String> xRobotsTags,
            String title,
            String metaDescription,
            Presence hreflang,
            Presence invalidHreflang,
            Presence canonicalDestinations,
            Presence internalLinks,
            Metrics contentMetrics) {}

    // Only presence matters for eligibility. Avoid materializing thousands of link and alternate
    // objects.
    @JsonDeserialize(using = PresenceReader.class)
    private enum Presence {
        EMPTY,
        PRESENT
    }

    private static final class PresenceReader extends ValueDeserializer<Presence> {
        @Override
        public Presence deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.START_ARRAY) {
                parser.skipChildren();
                return null;
            }
            boolean found = false;
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                parser.skipChildren();
                found = true;
            }
            return found ? Presence.PRESENT : Presence.EMPTY;
        }
    }

    private record Metrics(String fingerprint) {}

    private record Declaration(String url) {
        private Declaration {
            url = CrawlUrls.reportIdentity(url);
        }
    }

    private record Sitemap(boolean incomplete, boolean discoveryIncomplete, List<Listing> urls) {}

    private record Listing(Declaration declaration, String outcome, Integer statusCode) {}

    private record Graph(boolean truncated, boolean incomplete, List<Node> pages) {}

    private record Node(String url, boolean inspected, Integer depth) {
        private Node {
            url = CrawlUrls.reportIdentity(url);
        }
    }

    private record Key(String rule, String source) {
        private Key {
            source = CrawlUrls.reportIdentity(source);
        }
    }

    private record Evidence(String outcome, List<String> urls) {}

    record Finding(
            Key key, Severity severity, String category, String message, Evidence evidence) {}

    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    public static ActionPlan derive(byte[] bytes) {
        return derive(project(bytes), (issue, urls) -> {});
    }

    static Report project(byte[] bytes) {
        return JSON.readValue(bytes, Report.class);
    }

    static ActionPlan derive(
            Report report, java.util.function.BiConsumer<Issue, Set<String>> collect) {
        var limits = new ArrayList<String>();
        var populations = new EnumMap<Population, Set<String>>(Population.class);
        for (var type : Population.values()) populations.put(type, new HashSet<>());
        var coverage = report.coverage;
        var pages = coverage == null ? List.<Page>of() : safe(coverage.urls);
        if (pages.isEmpty()) limits.add("No URL coverage was recorded.");
        if (coverage != null
                && (!Boolean.FALSE.equals(coverage.discoveryTruncated)
                        || !Boolean.FALSE.equals(coverage.queueTruncated)
                        || present(coverage.robotsError)
                        || pages.stream().anyMatch(p -> !"FETCHED".equals(p.state)))) {
            limits.add("Crawl coverage is incomplete. Counts describe observed URLs only.");
        }
        var missingFields = EnumSet.noneOf(Population.class);
        for (var page : pages) {
            if (!"FETCHED".equals(page.state) || page.statusCode == null) continue;
            if (CrawlUrls.isRedirect(page.statusCode)) populations.get(REDIRECTS).add(page.url);
            Html html = page.html;
            if (html == null || page.statusCode < 200 || page.statusCode >= 300) continue;
            populations.get(HTML).add(page.url);
            if (html.title == null) missingFields.add(TITLE);
            if (html.metaDescription == null) missingFields.add(DESCRIPTION);
            if (present(html.title)) populations.get(TITLE).add(page.url);
            if (present(html.metaDescription)) populations.get(DESCRIPTION).add(page.url);
            if (html.internalLinks == null) missingFields.add(LINKS);
            if (html.canonicalDestinations == null) missingFields.add(CANONICAL);
            if (html.hreflang == null) missingFields.add(ALTERNATES);
            if (html.hreflang == null || html.invalidHreflang == null)
                missingFields.add(DECLARATIONS);
            if (html.internalLinks == Presence.PRESENT) populations.get(LINKS).add(page.url);
            if (html.canonicalDestinations == Presence.PRESENT)
                populations.get(CANONICAL).add(page.url);
            boolean alternate = html.hreflang == Presence.PRESENT;
            if (alternate) populations.get(ALTERNATES).add(page.url);
            if (alternate || html.invalidHreflang == Presence.PRESENT)
                populations.get(DECLARATIONS).add(page.url);
            if (html.contentMetrics != null) {
                populations.get(METRICS).add(page.url);
                if (present(html.contentMetrics.fingerprint))
                    populations.get(FINGERPRINT).add(page.url);
            }
        }
        missingFields.forEach(type -> populations.get(type).clear());
        boolean crawlIncomplete = !limits.isEmpty();
        var sitemap = report.sitemap;
        boolean sitemapLimited =
                sitemap == null || sitemap.incomplete || sitemap.discoveryIncomplete;
        if (sitemapLimited)
            limits.add(
                    sitemap == null
                            ? "Sitemap evidence was not recorded."
                            : "Sitemap coverage is incomplete.");
        for (var row : sitemap == null ? List.<Listing>of() : safe(sitemap.urls)) {
            if (!"FETCHED".equals(row.outcome) || row.statusCode == null || row.declaration == null)
                continue;
            populations.get(LISTED).add(row.declaration.url);
            if (row.statusCode >= 200 && row.statusCode < 300)
                populations.get(SUCCESS_LISTED).add(row.declaration.url);
        }
        var graph = report.architecture;
        boolean graphLimited = graph == null || graph.incomplete || graph.truncated;
        if (graphLimited)
            limits.add(
                    graph == null
                            ? "Link architecture was not recorded."
                            : "Link evidence is incomplete.");
        for (var node : graphLimited ? List.<Node>of() : safe(graph.pages)) {
            if (node.inspected && node.depth != null && node.depth > 0)
                populations.get(DEPTH).add(node.url);
        }
        if (report.findings == null) limits.add("This report has no findings section.");
        var groups = new EnumMap<Rule, Group>(Rule.class);
        int index = 0;
        for (var finding : safe(report.findings)) {
            Rule rule;
            try {
                rule = Rule.valueOf(finding.key.rule);
            } catch (IllegalArgumentException unknown) {
                if (!limits.contains("Some rules have no priority definition."))
                    limits.add("Some rules have no priority definition.");
                index++;
                continue;
            }
            groups.computeIfAbsent(rule, Group::new).add(finding, index++);
        }
        var issues = new ArrayList<Issue>();
        groups.forEach(
                (rule, group) -> {
                    boolean limited =
                            crawlIncomplete
                                    || (rule.name().startsWith("SITEMAP_") && sitemapLimited)
                                    || (rule.population == DEPTH
                                                    || rule == Rule.POTENTIAL_ORPHAN_PAGE
                                                    || rule == Rule.INTERNAL_LINKING_OPPORTUNITY
                                                    || rule == Rule.EMPTY_INTERNAL_LINK_ANCHOR)
                                            && graphLimited;
                    var issue = group.issue(populations.get(rule.population), limited);
                    issues.add(issue);
                    collect.accept(issue, Collections.unmodifiableSet(group.urls));
                });
        issues.sort(
                Comparator.comparing(Issue::priority)
                        .thenComparing(Comparator.comparingInt(Issue::affectedCount).reversed())
                        .thenComparing(issue -> issue.rule.name()));
        return new ActionPlan(List.copyOf(issues), List.copyOf(limits));
    }

    private static final class Group {
        private final Rule rule;
        private final Set<String> urls = new HashSet<>();
        private final EnumSet<Severity> severities = EnumSet.noneOf(Severity.class);
        private int total, unverified, sampleIndex;
        private Finding sample;
        private boolean missing;

        Group(Rule rule) {
            this.rule = rule;
        }

        void add(Finding finding, int index) {
            boolean uncertain =
                    finding.evidence != null && "UNVERIFIED".equals(finding.evidence.outcome)
                            || rule == Rule.HREFLANG_RECIPROCITY
                                    && "target not verified".equals(finding.message);
            if (sample == null || !uncertain && total == unverified) {
                sample = finding;
                sampleIndex = index;
            }
            total++;
            if (uncertain) unverified++;
            if (finding.severity != null) severities.add(finding.severity);
            else missing = true;
            if (rule.groupedUrls()) {
                var members =
                        finding.evidence == null ? List.<String>of() : safe(finding.evidence.urls);
                if (members.isEmpty()) missing = true;
                else members.forEach(value -> urls.add(CrawlUrls.reportIdentity(value)));
            } else urls.add(finding.key.source);
        }

        Issue issue(Set<String> eligible, boolean incomplete) {
            var limits = new ArrayList<String>();
            if (incomplete) limits.add("Coverage is partial.");
            if (unverified > 0)
                limits.add(unverified + " unverified checks included in the counts.");
            if (missing) limits.add("Some classifications or group members are unavailable.");
            if (rule == Rule.NOINDEX) limits.add("A noindex directive may be intentional.");
            if (rule == Rule.POTENTIAL_ORPHAN_PAGE)
                limits.add("No incoming links were observed within this crawl.");
            if (rule == Rule.SITEMAP_INVALID_URL)
                limits.add("Affected URLs identify the declaring sitemap documents.");
            Integer count =
                    !missing && !eligible.isEmpty() && eligible.containsAll(urls)
                            ? eligible.size()
                            : null;
            if (count == null) limits.add("No reliable eligibility denominator was recorded.");
            Double percent =
                    count == null ? null : Math.round(10000.0 * urls.size() / count) / 100.0;
            var severity = severities.isEmpty() ? null : Collections.max(severities);
            var decision =
                    IssuePriority.decide(
                            rule,
                            severity,
                            urls.size(),
                            count,
                            incomplete || missing || unverified > 0,
                            unverified == total);
            String message = sample.message == null ? "" : sample.message;
            if (message.codePointCount(0, message.length()) > 240) {
                message = message.substring(0, message.offsetByCodePoints(0, 239)) + "…";
            }
            return new Issue(
                    rule,
                    sample.category,
                    severity,
                    List.copyOf(severities),
                    rule.baseline,
                    decision.priority(),
                    total,
                    unverified,
                    urls.size(),
                    count,
                    percent,
                    rule.population.label,
                    rule.groupedUrls(),
                    sampleIndex,
                    message,
                    List.copyOf(limits),
                    decision.rationale());
        }
    }
}
