package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class AuditTrendsTest {

    @Test
    void headerRestrictionsApplyWithoutHtml() {
        var data =
"""
{"coverage":{"urls":[{"url":"a","state":"FETCHED","statusCode":200,"xRobotsTags":["noindex"]},{"url":"b","state":"FETCHED","statusCode":200,"html":{}}]},"findings":[]}
""";
        var point = new AuditTrends().add(data.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, point.noindex());
        assertEquals(1, point.unknown());
        assertEquals(0, point.eligible());
    }

    @Test
    void distinctUrlsAndEvidenceAcrossEqualSizedCrawls() {
        var data =
                """
                {"configuration":{"maxPages":7},"coverage":{"urls":[
                  {"url":"a","state":"FETCHED","statusCode":200,"html":{"metaRobots":[],"xRobotsTags":[]}},
                  {"url":"b","state":"FETCHED","statusCode":200,"html":{"metaRobots":["noindex"]}},
                  {"url":"c","state":"FETCHED","statusCode":200,"html":{}},
                  {"url":"d","state":"FETCHED","statusCode":404},
                  {"url":"e","state":"FETCHED","statusCode":503},
                  {"url":"f","state":"UNVISITED"}]},
                 "findings":[
                  {"key":{"rule":"DUPLICATE_PAGE_TITLE","source":"origin"},"severity":"LOW","evidence":{"urls":["a","b","a"]}},
                  {"key":{"rule":"MISSING_CANONICAL","source":"a"},"severity":"LOW"},
                  {"key":{"rule":"MISSING_PAGE_TITLE","source":"a"},"severity":"MEDIUM"}]}
                """;
        var trends = new AuditTrends();
        var point = trends.add(data.getBytes(StandardCharsets.UTF_8));
        assertEquals(3, point.findings());
        assertEquals(2, point.affected());
        assertEquals(2, point.affectedByPriority().get(IssuePriority.Level.P3));
        assertEquals(1, point.affectedByPriority().get(IssuePriority.Level.P2));
        assertEquals(1, point.eligible());
        assertEquals(1, point.noindex());
        assertEquals(1, point.unknown());
        assertEquals(1, point.clientErrors());
        assertEquals(1, point.serverErrors());
        assertTrue(point.warnings().stream().anyMatch(s -> s.contains("incomplete")));
        var changed =
                trends.add(
                        data.replace("\"f\"", "\"g\"")
                                .replace("maxPages\":7", "maxPages\":8")
                                .getBytes(StandardCharsets.UTF_8));
        assertTrue(changed.warnings().stream().anyMatch(s -> s.contains("settings")));
        assertTrue(changed.warnings().stream().anyMatch(s -> s.contains("Observed URLs")));
    }

    @Test
    void historicalAuditMatchesActionPlan() throws Exception {
        var bytes = Files.readAllBytes(Path.of("src/test/resources/audit-v0.8.0.json"));
        var point = new AuditTrends().add(bytes);
        assertEquals(1, point.noindex());
        assertEquals(1, point.affected());
        for (var issue : ActionPlan.derive(bytes).issues()) {
            assertTrue(
                    point.issues()
                            .contains(
                                    new AuditTrends.IssueCount(
                                            issue.rule(),
                                            issue.priority(),
                                            issue.findingCount(),
                                            issue.affectedCount(),
                                            issue.unverifiedCount())));
        }
    }
}
