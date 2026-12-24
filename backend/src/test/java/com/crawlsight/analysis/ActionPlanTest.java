package com.crawlsight.analysis;

import static com.crawlsight.analysis.IssuePriority.Level.*;
import static com.crawlsight.analysis.IssuePriority.Rule.*;
import static com.crawlsight.model.SeoFinding.Severity.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class ActionPlanTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void publishedReportIsStableAndKeepsSeveritySeparateFromPriority() throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of("src/test/resources/audit-v0.8.0.json"));
        var plan = ActionPlan.derive(bytes);
        assertEquals(plan, ActionPlan.derive(bytes));
        assertEquals(6, plan.issues().size());
        var critical = plan.issues().getFirst();
        assertEquals(CONFLICTING_INDEXABILITY, critical.rule());
        assertEquals(MEDIUM, critical.severity());
        assertEquals(P1, critical.priority());
        assertTrue(critical.rationale().contains("indexing"));
        var minor =
                plan.issues().stream()
                        .filter(i -> i.rule() == SHORT_TITLE)
                        .findFirst()
                        .orElseThrow();
        assertEquals(P4, minor.priority());
        assertEquals(100.0, minor.affectedPercent());
    }

    @Test
    void reachCanElevateOnlyEligibleConfirmedIssues() {
        assertEquals(
                P4, IssuePriority.decide(SHORT_TITLE, INFO, 1000, 1000, false, false).priority());
        assertEquals(
                P1, IssuePriority.decide(SITEMAP_URL_5XX, HIGH, 5, 25, false, false).priority());
        assertEquals(
                P2, IssuePriority.decide(SITEMAP_URL_5XX, HIGH, 5, 26, false, false).priority());
        assertEquals(
                P2, IssuePriority.decide(SITEMAP_URL_5XX, HIGH, 5, 25, true, false).priority());
        assertEquals(
                P3, IssuePriority.decide(MISSING_CANONICAL, LOW, 20, 20, false, false).priority());
        assertEquals(
                P2,
                IssuePriority.decide(CONFLICTING_CANONICALS, LOW, 1, 20, false, false).priority());
        assertEquals(
                P2,
                IssuePriority.decide(DUPLICATE_PAGE_TITLE, MEDIUM, 5, 10, false, false).priority());
        assertEquals(
                P3,
                IssuePriority.decide(DUPLICATE_PAGE_TITLE, LOW, 5, 10, false, false).priority());
        assertEquals(
                P3,
                IssuePriority.decide(DUPLICATE_PAGE_TITLE, MEDIUM, 4, 10, false, false).priority());
    }

    @Test
    void limitedApplicabilityMixedVerificationAndPartialCoverage() {
        var plan =
                parse(
                        """
                        {"coverage":{"queueTruncated":true,"discoveryTruncated":false,"urls":[
                          {"url":"a","state":"FETCHED","statusCode":200,"html":{"hreflang":[{}]}},
                          {"url":"b","state":"FETCHED","statusCode":200,"html":{"hreflang":[{}]}},
                          {"url":"c","state":"FETCHED","statusCode":200,"html":{"hreflang":[]}}]},
                         "findings":[
                          {"key":{"rule":"HREFLANG_RECIPROCITY","source":"a"},"severity":"INFO","evidence":{"outcome":"UNVERIFIED"}},
                          {"key":{"rule":"HREFLANG_RECIPROCITY","source":"a"},"severity":"MEDIUM","message":"missing return link"}]}
                        """);
        var issue = plan.issues().getFirst();
        assertEquals(1, issue.affectedCount());
        assertEquals(2, issue.findingCount());
        assertEquals(2, issue.eligibleCount());
        assertEquals(50.0, issue.affectedPercent());
        assertEquals(1, issue.unverifiedCount());
        assertEquals(1, issue.sampleIndex());
        assertEquals(List.of(INFO, MEDIUM), issue.severities());
        assertTrue(plan.limitations().getFirst().contains("incomplete"));
    }

    @Test
    void missingDeclarationsDoNotImplyEmptyArrays() {
        var plan =
                parse(
                        """
                        {"coverage":{"queueTruncated":false,"discoveryTruncated":false,"urls":[
                          {"url":"a","state":"FETCHED","statusCode":200,"html":{"hreflang":[{}],"internalLinks":["d"]}},
                          {"url":"b","state":"FETCHED","statusCode":200,"html":{"internalLinks":[]}}]},
                         "findings":[
                          {"key":{"rule":"HREFLANG_TARGET_ERROR","source":"a"},"severity":"MEDIUM"},
                          {"key":{"rule":"BROKEN_INTERNAL_LINK","source":"a"},"severity":"MEDIUM"}]}
                        """);
        assertNull(
                plan.issues().stream()
                        .filter(i -> i.rule() == HREFLANG_TARGET_ERROR)
                        .findFirst()
                        .orElseThrow()
                        .eligibleCount());
        assertEquals(
                1,
                plan.issues().stream()
                        .filter(i -> i.rule() == BROKEN_INTERNAL_LINK)
                        .findFirst()
                        .orElseThrow()
                        .eligibleCount());
    }

    @Test
    void duplicateMembersExcludeOriginAndUnknownEvidenceStaysUnknown() {
        var issue =
                parse(
                                """
                                {"findings":[{"key":{"rule":"DUPLICATE_META_DESCRIPTION","source":"origin"},
                                 "severity":"LOW","evidence":{"urls":["a","b","a"]}}]}
                                """)
                        .issues()
                        .getFirst();
        assertEquals(2, issue.affectedCount());
        assertNull(issue.eligibleCount());
        assertNull(issue.affectedPercent());
        assertFalse(issue.limitations().isEmpty());
        var unchecked =
                parse(
                                """
                                {"findings":[{"key":{"rule":"HREFLANG_RECIPROCITY","source":"a"},
                                  "severity":"INFO","message":"target not verified"}]}
                                """)
                        .issues()
                        .getFirst();
        assertEquals(P4, unchecked.priority());
        assertEquals(1, unchecked.unverifiedCount());
        assertTrue(parse("{\"findings\":[]}").issues().isEmpty());
        assertFalse(parse("{}").limitations().isEmpty());
    }

    @Test
    void nearLimitReportProducesOneBoundedSummaryPerRule() {
        var root = JSON.createObjectNode();
        var findings = root.putArray("findings");
        for (int i = 0; i < 10000; i++) {
            findings.addObject()
                    .put("message", "x".repeat(660))
                    .put("severity", "MEDIUM")
                    .putObject("key")
                    .put("source", "https://example.org/" + i)
                    .put("rule", "BROKEN_INTERNAL_LINK");
        }
        var bytes = JSON.writeValueAsBytes(root);
        assertTrue(bytes.length > 7 * 1024 * 1024 && bytes.length < 8 * 1024 * 1024);
        var plan = ActionPlan.derive(bytes);
        assertEquals(1, plan.issues().size());
        assertEquals(10000, plan.issues().getFirst().affectedCount());
        assertTrue(JSON.writeValueAsBytes(plan).length < 2048);
        var point = new AuditTrends().add(bytes);
        assertEquals(10000, point.affected());
        assertTrue(JSON.writeValueAsBytes(point).length < 2048);
    }

    private static ActionPlan parse(String json) {
        return ActionPlan.derive(json.getBytes(StandardCharsets.UTF_8));
    }
}
