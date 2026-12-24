package com.crawlsight.api.jobs;

import com.crawlsight.analysis.ActionPlan;
import com.crawlsight.api.ApiErrorController.ApiError;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(path = "/api/v1/jobs", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CrawlJobController {
    private final CrawlJobService jobs;

    public CrawlJobController(CrawlJobService jobs) {
        this.jobs = jobs;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CrawlJob> start(@RequestBody CrawlRequest request) {
        if (request.url() == null || request.url().isBlank() || request.url().length() > 4096) {
            throw new IllegalArgumentException("Provide a crawl URL of at most 4096 characters.");
        }
        int maxPages = CrawlJobService.pageBudget(request.maxPages(), request.preset());
        long delayMillis = request.delayMillis() == null ? 1000 : request.delayMillis();
        var job =
                jobs.submit(
                        URI.create(request.url()),
                        new CrawlJobService.CrawlOptions(maxPages, delayMillis, request.scope()));
        return ResponseEntity.accepted().location(URI.create("/api/v1/jobs/" + job.id())).body(job);
    }

    @GetMapping
    public List<CrawlJob> list() {
        return jobs.list();
    }

    @GetMapping("/limits")
    public CrawlJobService.Budget limits() {
        return jobs.budget();
    }

    @GetMapping("/{id}")
    public CrawlJob status(@PathVariable UUID id) {
        return jobs.find(id).orElseThrow(CrawlJobService.UnknownJob::new);
    }

    @PostMapping("/{id}/cancel")
    public CrawlJob cancel(@PathVariable UUID id) {
        return jobs.cancel(id).orElseThrow(CrawlJobService.UnknownJob::new);
    }

    @GetMapping("/{id}/report/action-plan")
    public ActionPlan actionPlan(@PathVariable UUID id) {
        return ActionPlan.derive(jobs.report(id));
    }

    @GetMapping("/{id}/report/architecture")
    public com.crawlsight.api.ArchitectureResource.GraphPage architecture(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "25") int size,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "pages")
                    String collection,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String url,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "recorded")
                    String order) {
        return com.crawlsight.api.ArchitectureResource.page(
                jobs.report(id), page, size, collection, url, order);
    }

    @GetMapping("/{id}/report/architecture/export")
    public ResponseEntity<JsonNode> architectureExport(@PathVariable UUID id) {
        return com.crawlsight.api.ArchitectureResource.export(jobs.report(id));
    }

    @GetMapping("/{id}/report")
    public ResponseEntity<byte[]> report(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(jobs.report(id));
    }

    @ExceptionHandler(CrawlJobService.UnknownJob.class)
    ResponseEntity<ApiError> unknownJob() {
        return error(404, "JOB_NOT_FOUND", "No retained job has that ID.");
    }

    @ExceptionHandler(CrawlJobService.ReportUnavailable.class)
    ResponseEntity<ApiError> reportUnavailable(CrawlJobService.ReportUnavailable failure) {
        if (failure.code == CrawlJob.ErrorCode.REPORT_SIZE_LIMIT_EXCEEDED) {
            return error(
                    409,
                    failure.code.name(),
                    "The report exceeded 8 MiB. Reduce the page budget or narrow the crawl scope.");
        }
        return error(409, "REPORT_UNAVAILABLE", "This job has no completed report.");
    }

    @ExceptionHandler(DestinationPolicy.ProhibitedDestinationException.class)
    ResponseEntity<ApiError> prohibitedDestination() {
        return error(403, "DESTINATION_PROHIBITED", "The crawl destination is not permitted.");
    }

    @ExceptionHandler(com.crawlsight.persistence.CrawlHistory.OriginBusy.class)
    ResponseEntity<ApiError> originBusy() {
        return error(429, "ORIGIN_BUSY", "This origin already has a queued or running crawl.");
    }

    @ExceptionHandler(CrawlJobService.QueueFullException.class)
    ResponseEntity<ApiError> queueFull() {
        return error(429, "QUEUE_FULL", "The crawl queue is full.");
    }

    @ExceptionHandler(DestinationAdmission.Unavailable.class)
    ResponseEntity<ApiError> destinationUnavailable(DestinationAdmission.Unavailable exception) {
        return error(503, "DESTINATION_VALIDATION_UNAVAILABLE", exception.getMessage());
    }

    @ExceptionHandler({
        org.springframework.dao.DataAccessException.class,
        org.springframework.transaction.TransactionException.class,
        CrawlJobService.ExecutionUnavailable.class
    })
    ResponseEntity<ApiError> persistenceUnavailable() {
        return error(
                503, "JOB_STORAGE_UNAVAILABLE", "The job database is temporarily unavailable.");
    }

    @ExceptionHandler(com.crawlsight.persistence.CrawlHistory.StorageQuotaExceeded.class)
    ResponseEntity<ApiError> storageFull() {
        return error(507, "JOB_STORAGE_FULL", "Persistent crawl job quota exceeded.");
    }

    @ExceptionHandler(CrawlJobService.BudgetExceeded.class)
    ResponseEntity<ApiError> pageBudgetExceeded() {
        return error(
                400,
                "INVALID_CRAWL_CONFIGURATION",
                "This server allows up to "
                        + jobs.budget().maxPages()
                        + " pages per crawl. Reduce the page limit and try again.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> invalidConfiguration() {
        return error(
                400,
                "INVALID_CRAWL_CONFIGURATION",
                "Provide an absolute HTTP(S) URL and valid crawl limits.");
    }

    private static ResponseEntity<ApiError> error(int status, String code, String message) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError(code, message));
    }

    public record CrawlRequest(
            String url,
            Integer maxPages,
            Long delayMillis,
            CrawlJobService.Preset preset,
            com.crawlsight.crawler.CrawlScope scope) {}
}
