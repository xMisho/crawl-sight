package com.crawlsight.api.jobs;

import com.crawlsight.api.ApiErrorController.ApiError;
import com.crawlsight.api.HistoryApiController.Page;
import com.crawlsight.persistence.CrawlHistory;
import com.crawlsight.persistence.CrawlHistory.ScheduleStatus;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(path = "/api/v1/schedules", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
public class CrawlScheduleController {
    private final CrawlHistory history;
    private final CrawlJobService jobs;
    private final int quota;

    public CrawlScheduleController(
            CrawlHistory history,
            CrawlJobService jobs,
            @Value("${crawlsight.schedules.max-count:100}") int quota) {
        if (quota < 1) throw new IllegalArgumentException("The schedule quota must be positive.");
        this.history = history;
        this.jobs = jobs;
        this.quota = quota;
    }

    @GetMapping
    public Page<ScheduleView> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return page(
                history.schedules(size + 1, offset(page, size)).stream()
                        .map(ScheduleView::from)
                        .toList(),
                page,
                size);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ScheduleView> create(@RequestBody ScheduleRequest input) {
        Instant now = Instant.now();
        var schedule = input.config(UUID.randomUUID(), now);
        jobs.validateSchedule(schedule);
        if (!history.createScheduleWithinQuota(
                schedule, !Boolean.FALSE.equals(input.enabled()), now, quota)) {
            throw new ScheduleQuotaExceeded();
        }
        return ResponseEntity.created(URI.create("/api/v1/schedules/" + schedule.id()))
                .body(get(schedule.id()));
    }

    @GetMapping("/{id}")
    public ScheduleView get(@PathVariable UUID id) {
        return ScheduleView.from(history.schedule(id).orElseThrow(UnknownSchedule::new));
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ScheduleView edit(@PathVariable UUID id, @RequestBody ScheduleRequest input) {
        if (input.enabled() != null)
            throw new IllegalArgumentException("Use pause or resume to change enabled state.");
        var schedule = input.config(id, Instant.now());
        history.schedule(id).orElseThrow(UnknownSchedule::new);
        jobs.validateSchedule(schedule);
        return ScheduleView.from(
                history.editSchedule(schedule, input.nextRunAt())
                        .orElseThrow(UnknownSchedule::new));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (!history.deleteSchedule(id)) throw new UnknownSchedule();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/pause")
    public ScheduleView pause(@PathVariable UUID id) {
        return ScheduleView.from(
                history.enableSchedule(id, false).orElseThrow(UnknownSchedule::new));
    }

    @PostMapping("/{id}/resume")
    public ScheduleView resume(@PathVariable UUID id) {
        return ScheduleView.from(
                history.enableSchedule(id, true).orElseThrow(UnknownSchedule::new));
    }

    @PostMapping("/{id}/run")
    public ResponseEntity<CrawlJob> run(@PathVariable UUID id) {
        var schedule = history.schedule(id).orElseThrow(UnknownSchedule::new).config();
        var job =
                jobs.runSchedule(schedule, Instant.now())
                        .orElseThrow(
                                () -> {
                                    if (history.schedule(id).isEmpty())
                                        return new UnknownSchedule();
                                    return new ScheduleConflict();
                                });
        return ResponseEntity.accepted().location(URI.create("/api/v1/jobs/" + job.id())).body(job);
    }

    @GetMapping("/{id}/jobs")
    public Page<CrawlJob> history(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var rows =
                history.scheduleJobs(id, size + 1, offset(page, size))
                        .orElseThrow(UnknownSchedule::new);
        return page(rows, page, size);
    }

    private static long offset(int page, int size) {
        if (page < 0 || size < 1 || size > 50)
            throw new IllegalArgumentException("Use page >= 0 and size 1–50.");
        return (long) page * size;
    }

    private static <T> Page<T> page(List<T> rows, int page, int size) {
        boolean hasMore = rows.size() > size;
        return new Page<>(hasMore ? rows.subList(0, size) : rows, page, size, hasMore);
    }

    @ExceptionHandler(UnknownSchedule.class)
    ResponseEntity<ApiError> unknown() {
        return error(404, "SCHEDULE_NOT_FOUND", "No schedule has that ID.");
    }

    @ExceptionHandler(ScheduleConflict.class)
    ResponseEntity<ApiError> conflict() {
        return error(
                409,
                "SCHEDULE_CONFLICT",
                "The schedule has an active job or changed during admission.");
    }

    @ExceptionHandler(com.crawlsight.persistence.CrawlHistory.OriginBusy.class)
    ResponseEntity<ApiError> originBusy() {
        return error(429, "ORIGIN_BUSY", "This origin already has a queued or running crawl.");
    }

    @ExceptionHandler(CrawlJobService.QueueFullException.class)
    ResponseEntity<ApiError> queueFull() {
        return error(429, "QUEUE_FULL", "The crawl queue is full.");
    }

    @ExceptionHandler(ScheduleQuotaExceeded.class)
    ResponseEntity<ApiError> scheduleQuota() {
        return error(507, "SCHEDULE_STORAGE_FULL", "The schedule quota is full.");
    }

    @ExceptionHandler(CrawlHistory.StorageQuotaExceeded.class)
    ResponseEntity<ApiError> jobQuota() {
        return error(507, "JOB_STORAGE_FULL", "Persistent crawl job quota exceeded.");
    }

    @ExceptionHandler(DestinationPolicy.ProhibitedDestinationException.class)
    ResponseEntity<ApiError> prohibited() {
        return error(403, "DESTINATION_PROHIBITED", "The crawl destination is not permitted.");
    }

    @ExceptionHandler(DestinationAdmission.Unavailable.class)
    ResponseEntity<ApiError> destinationUnavailable(DestinationAdmission.Unavailable exception) {
        return error(503, "DESTINATION_VALIDATION_UNAVAILABLE", exception.getMessage());
    }

    @ExceptionHandler({
        DataAccessException.class,
        TransactionException.class,
        CrawlJobService.ExecutionUnavailable.class
    })
    ResponseEntity<ApiError> unavailable() {
        return error(
                503, "JOB_STORAGE_UNAVAILABLE", "The job database is temporarily unavailable.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> invalid(IllegalArgumentException exception) {
        return error(400, "INVALID_SCHEDULE", exception.getMessage());
    }

    private static ResponseEntity<ApiError> error(int status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message));
    }

    public record ScheduleRequest(
            String url,
            Integer maxPages,
            Long delayMillis,
            CrawlSchedule.Recurrence recurrence,
            Integer intervalSeconds,
            Instant nextRunAt,
            Boolean enabled,
            CrawlJobService.Preset preset,
            com.crawlsight.crawler.CrawlScope scope) {
        CrawlSchedule config(UUID id, Instant now) {
            if (url == null || url.length() > 4096 || recurrence == null) {
                throw new IllegalArgumentException("Provide a crawl URL and recurrence.");
            }
            int seconds =
                    switch (recurrence) {
                        case DAILY -> intervalSeconds == null ? 86400 : intervalSeconds;
                        case WEEKLY -> intervalSeconds == null ? 604800 : intervalSeconds;
                        case CUSTOM -> intervalSeconds == null ? 0 : intervalSeconds;
                    };
            URI destination;
            try {
                destination = URI.create(url);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Provide an absolute HTTP(S) crawl URL without credentials.");
            }
            return new CrawlSchedule(
                    id,
                    destination,
                    new CrawlJobService.CrawlOptions(
                            CrawlJobService.pageBudget(maxPages, preset),
                            delayMillis == null ? 1000 : delayMillis,
                            scope),
                    recurrence,
                    seconds,
                    nextRunAt == null ? now : nextRunAt);
        }
    }

    public record ScheduleView(
            UUID id,
            URI url,
            int maxPages,
            long delayMillis,
            CrawlSchedule.Recurrence recurrence,
            int intervalSeconds,
            boolean enabled,
            Instant createdAt,
            Instant nextRunAt,
            Instant lastRunAt,
            UUID lastJobId,
            Instant retryAfter,
            String lastError,
            com.crawlsight.crawler.CrawlScope scope) {
        static ScheduleView from(ScheduleStatus status) {
            var config = status.config();
            return new ScheduleView(
                    config.id(),
                    config.destination(),
                    config.options().maxPages(),
                    config.options().delayMillis(),
                    config.recurrence(),
                    config.intervalSeconds(),
                    status.enabled(),
                    status.createdAt(),
                    config.dueAt(),
                    status.lastRunAt(),
                    status.lastJobId(),
                    status.retryAfter(),
                    status.lastError(),
                    config.options().scope());
        }
    }

    private static final class UnknownSchedule extends RuntimeException {}

    private static final class ScheduleConflict extends RuntimeException {}

    private static final class ScheduleQuotaExceeded extends RuntimeException {}
}
