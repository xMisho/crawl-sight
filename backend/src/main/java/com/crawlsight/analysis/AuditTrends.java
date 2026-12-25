package com.crawlsight.analysis;

import com.crawlsight.analysis.IssuePriority.Level;
import com.crawlsight.analysis.IssuePriority.Rule;

import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Request-local accumulator. Retain only the preceding coverage and configuration for comparison.
 */
public final class AuditTrends {
    public record IssueCount(
            Rule rule, Level priority, int findings, int affected, int unverified) {}

    public record Point(
            Map<String, Integer> states,
            Map<String, Integer> severities,
            int findings,
            int affected,
            Map<Level, Integer> affectedByPriority,
            int eligible,
            int noindex,
            int unknown,
            int clientErrors,
            int serverErrors,
            List<IssueCount> issues,
            List<String> warnings) {}

    private record Scope(
            String startUrl,
            JsonNode configuration,
            Integer discovered,
            Map<String, String> states) {}

    private Scope previous;

    public Point add(byte[] bytes) {
        var report = ActionPlan.project(bytes);
        var coverage = report.coverage();
        var states = new TreeMap<String, Integer>();
        var severities = new TreeMap<String, Integer>();
        var observed = new HashMap<String, String>();
        var affected = new HashSet<String>();
        var byPriority = new EnumMap<Level, Set<String>>(Level.class);
        var issues = new ArrayList<IssueCount>();
        var plan =
                ActionPlan.derive(
                        report,
                        (issue, urls) -> {
                            affected.addAll(urls);
                            byPriority
                                    .computeIfAbsent(issue.priority(), ignored -> new HashSet<>())
                                    .addAll(urls);
                            issues.add(
                                    new IssueCount(
                                            issue.rule(),
                                            issue.priority(),
                                            issue.findingCount(),
                                            issue.affectedCount(),
                                            issue.unverifiedCount()));
                        });
        var counts = new EnumMap<Level, Integer>(Level.class);
        byPriority.forEach((level, urls) -> counts.put(level, urls.size()));
        var warnings = new ArrayList<>(plan.limitations());
        var findings =
                report.findings() == null ? List.<ActionPlan.Finding>of() : report.findings();
        for (var f : findings)
            severities.merge(
                    f.severity() == null ? "UNKNOWN" : f.severity().name(), 1, Integer::sum);
        int eligible = 0, noindex = 0, unknown = 0, clientErrors = 0, serverErrors = 0;
        if (coverage != null && coverage.urls() != null)
            for (var page : coverage.urls()) {
                String state = Objects.toString(page.state(), "UNKNOWN");
                observed.put(page.url(), state);
                states.merge(state, 1, Integer::sum);
                if (!state.equals("FETCHED")) continue;
                Integer code = page.statusCode();
                var html = page.html();
                if (code != null && code >= 400 && code < 500) clientErrors++;
                else if (code != null && code >= 500 && code < 600) serverErrors++;
                else if (code == null || code < 200 || code >= 300) unknown++;
                else {
                    var headers =
                            html == null || html.xRobotsTags() == null
                                    ? page.xRobotsTags()
                                    : html.xRobotsTags();
                    var meta = html == null ? null : html.metaRobots();
                    if ((page.xRobotsTags() != null
                                    && Indexability.directives(List.of(), page.xRobotsTags())
                                            .noindex())
                            || Indexability.directives(
                                            meta == null ? List.of() : meta,
                                            headers == null ? List.of() : headers)
                                    .noindex()) noindex++;
                    else if (headers == null || meta == null) unknown++;
                    else eligible++;
                }
            }
        var scope =
                new Scope(
                        com.crawlsight.crawler.CrawlUrls.reportIdentity(report.startUrl()),
                        report.configuration(),
                        coverage == null ? null : coverage.discoveredUrls(),
                        observed);
        if (scope.configuration == null || scope.configuration.isNull())
            warnings.add("Crawl configuration was not recorded.");
        if (previous != null) {
            if (!Objects.equals(scope.configuration, previous.configuration)
                    || !Objects.equals(scope.startUrl, previous.startUrl))
                warnings.add("Crawl settings or starting URLs differ from the previous audit.");
            if (!Objects.equals(scope.discovered, previous.discovered)
                    || !scope.states.equals(previous.states))
                warnings.add("Observed URLs or coverage states differ from the previous audit.");
        }
        previous = scope;
        return new Point(
                states,
                severities,
                findings.size(),
                affected.size(),
                counts,
                eligible,
                noindex,
                unknown,
                clientErrors,
                serverErrors,
                issues,
                warnings);
    }
}
