package com.crawlsight.api;

import com.crawlsight.analysis.ActionPlan;
import com.crawlsight.analysis.AuditTrends;
import com.crawlsight.api.ApiErrorController.ApiError;
import com.crawlsight.api.jobs.CrawlJob;
import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.persistence.CrawlHistory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

@RestController
@RequestMapping(path = "/api/v1/history", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
public class HistoryApiController {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CrawlHistory history;

    public HistoryApiController(CrawlHistory history) {
        this.history = history;
    }

    @GetMapping("/websites")
    public Page<CrawlHistory.Website> websites(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        long offset = offset(page, size);
        return page(history.auditedWebsites(size + 1, offset), page, size);
    }

    @GetMapping("/websites/{websiteId}/jobs")
    public Page<CrawlJob> websiteJobs(
            @PathVariable UUID websiteId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        long offset = offset(page, size);
        if (!history.auditedWebsiteExists(websiteId)) throw new MissingWebsite();
        return page(history.websiteJobs(websiteId, size + 1, offset), page, size);
    }

    public record Trend(
            UUID jobId, String finishedAt, Integer maxPages, AuditTrends.Point metrics) {}

    @GetMapping("/websites/{websiteId}/trends")
    public List<Trend> trends(
            @PathVariable UUID websiteId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        if (from != null && to != null && from.isAfter(to))
            throw new IllegalArgumentException("Invalid date range.");
        if (!history.auditedWebsiteExists(websiteId)) throw new MissingWebsite();
        Instant start = from == null ? null : from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = to == null ? null : to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        var trends = new AuditTrends();
        var points = new ArrayList<Trend>();
        for (var job : history.trendJobs(websiteId, start, end).reversed()) {
            points.add(
                    new Trend(
                            job.id(),
                            job.finishedAt().toString(),
                            job.maxPages(),
                            trends.add(report(job.id()))));
        }
        return points;
    }

    @GetMapping("/progress")
    public Map<String, Map<String, Integer>> progress(
            @RequestParam UUID before, @RequestParam UUID after) {
        if (before.equals(after))
            throw new IllegalArgumentException("Choose two different audits.");
        var analysis =
                CrawlComparison.standard().analyzeRegression(readReport(before), readReport(after));
        var confirmed = new HashSet<>(analysis.confirmedRegressionKeys());
        var result = new TreeMap<String, Map<String, Integer>>();
        for (var change : analysis.comparison().changes()) {
            var counts = result.computeIfAbsent(change.key().rule(), ignored -> new TreeMap<>());
            String outcome =
                    analysis.comparison().originMismatch() == null
                            ? change.status().name()
                            : "UNVERIFIED";
            counts.merge(outcome, 1, Integer::sum);
            if (confirmed.contains(change.key())) counts.merge("CONFIRMED_NEW", 1, Integer::sum);
        }
        return result;
    }

    @GetMapping("/reports/{jobId}/action-plan")
    public ActionPlan actionPlan(@PathVariable UUID jobId) {
        return ActionPlan.derive(report(jobId));
    }

    @GetMapping("/reports/{jobId}/architecture")
    public com.crawlsight.api.ArchitectureResource.GraphPage architecture(
            @PathVariable UUID jobId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "25") int size,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "pages")
                    String collection,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String url,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "recorded")
                    String order) {
        return com.crawlsight.api.ArchitectureResource.page(
                report(jobId), page, size, collection, url, order);
    }

    @GetMapping("/reports/{jobId}/architecture/export")
    public ResponseEntity<JsonNode> architectureExport(@PathVariable UUID jobId) {
        return com.crawlsight.api.ArchitectureResource.export(report(jobId));
    }

    @GetMapping("/reports/{jobId}")
    public byte[] report(@PathVariable UUID jobId) {
        return history.report(jobId).orElseThrow(MissingReport::new);
    }

    @DeleteMapping("/reports/{jobId}")
    public ResponseEntity<Void> deleteReport(@PathVariable UUID jobId) {
        if (!history.deleteAudit(jobId)) throw new MissingReport();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/compare")
    public CrawlComparison.Result compare(@RequestParam UUID before, @RequestParam UUID after) {
        return CrawlComparison.standard().compare(readReport(before), readReport(after));
    }

    @GetMapping("/reports/{jobId}/summary")
    public Summary reportSummary(@PathVariable UUID jobId) {
        return summarize(jobId, readReport(jobId));
    }

    @GetMapping("/websites/{websiteId}/summary")
    public Summary websiteSummary(@PathVariable UUID websiteId) {
        UUID jobId = history.latestAudit(websiteId).orElseThrow(MissingWebsite::new);
        return reportSummary(jobId);
    }

    private JsonNode readReport(UUID jobId) {
        return JSON.readTree(report(jobId));
    }

    private static Summary summarize(UUID jobId, JsonNode report) {
        var severity = new TreeMap<String, Integer>();
        var category = new TreeMap<String, Integer>();
        var coverage = new TreeMap<String, Integer>();
        var findings = report.path("findings");
        for (var finding : findings) {
            severity.merge(finding.path("severity").asString("UNKNOWN"), 1, Integer::sum);
            category.merge(finding.path("category").asString("UNKNOWN"), 1, Integer::sum);
        }
        for (var url : report.at("/coverage/urls")) {
            coverage.merge(url.path("state").asString("UNKNOWN"), 1, Integer::sum);
        }
        return new Summary(
                jobId,
                report.path("startUrl").asString(null),
                report.path("finishedAt").asString(null),
                findings.size(),
                severity,
                category,
                coverage);
    }

    private static long offset(int page, int size) {
        if (page < 0 || size < 1 || size > 50)
            throw new IllegalArgumentException("Use page >= 0 and size 1–50.");
        return (long) page * size;
    }

    private static <T> Page<T> page(List<T> rows, int page, int size) {
        return new Page<>(
                rows.size() > size ? rows.subList(0, size) : rows, page, size, rows.size() > size);
    }

    @ExceptionHandler(MissingWebsite.class)
    ResponseEntity<ApiError> missingWebsite() {
        return ResponseEntity.status(404)
                .body(new ApiError("WEBSITE_NOT_FOUND", "No audited website has that ID."));
    }

    @ExceptionHandler(MissingReport.class)
    ResponseEntity<ApiError> missingReport() {
        return ResponseEntity.status(404)
                .body(new ApiError("REPORT_NOT_FOUND", "No persisted report has that job ID."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> invalidRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(new ApiError("INVALID_HISTORY_REQUEST", exception.getMessage()));
    }

    @ExceptionHandler({
        DataAccessException.class,
        org.springframework.transaction.TransactionException.class
    })
    ResponseEntity<ApiError> unavailable() {
        return ResponseEntity.status(503)
                .body(
                        new ApiError(
                                "JOB_STORAGE_UNAVAILABLE",
                                "The job database is temporarily unavailable."));
    }

    public record Page<T>(List<T> items, int page, int size, boolean hasMore) {}

    public record Summary(
            UUID jobId,
            String startUrl,
            String finishedAt,
            int findings,
            Map<String, Integer> bySeverity,
            Map<String, Integer> byCategory,
            Map<String, Integer> byCoverageState) {}

    private static final class MissingWebsite extends RuntimeException {}

    private static final class MissingReport extends RuntimeException {}
}
