package com.crawlsight.api;

import com.crawlsight.api.ApiErrorController.ApiError;
import com.crawlsight.api.HistoryApiController.Page;
import com.crawlsight.persistence.MonitoringStore;
import com.crawlsight.persistence.MonitoringStore.Notification;
import com.crawlsight.persistence.MonitoringStore.Regression;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
public class MonitoringController {
    private final MonitoringStore store;

    public MonitoringController(JdbcTemplate jdbc) {
        var bounded = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));
        bounded.setQueryTimeout(15);
        store = new MonitoringStore(bounded);
    }

    @GetMapping("/regressions")
    public Page<Regression> regressions(
            @RequestParam(required = false) UUID scheduleId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return page(store.regressions(scheduleId, size + 1, offset(page, size)), page, size);
    }

    @GetMapping("/regressions/{auditId}")
    public ResponseEntity<?> regression(@PathVariable UUID auditId) {
        return store.regression(auditId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(
                        () ->
                                error(
                                        404,
                                        "REGRESSION_NOT_FOUND",
                                        "No regression analysis exists for that audit."));
    }

    @GetMapping("/notifications")
    public Page<Notification> notifications(
            @RequestParam(required = false) Boolean unread,
            @RequestParam(required = false) NotificationType type,
            @RequestParam(required = false) Severity severity,
            @RequestParam(required = false) UUID scheduleId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return page(
                store.notifications(
                        unread,
                        type == null ? null : type.name(),
                        severity == null ? null : severity.name(),
                        scheduleId,
                        size + 1,
                        offset(page, size)),
                page,
                size);
    }

    @GetMapping("/notifications/unread-count")
    public UnreadCount unreadCount() {
        return new UnreadCount(store.unreadCount());
    }

    @PostMapping("/notifications/{id}/read")
    public ResponseEntity<?> read(@PathVariable UUID id) {
        return store.markRead(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(
                        () -> error(404, "NOTIFICATION_NOT_FOUND", "No notification has that ID."));
    }

    @PostMapping("/notifications/read-all")
    public ReadCount readAll() {
        return new ReadCount(store.markAllRead());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiError> unavailable() {
        return error(
                503,
                "JOB_STORAGE_UNAVAILABLE",
                "The monitoring database is temporarily unavailable.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> invalid(IllegalArgumentException exception) {
        return error(400, "INVALID_MONITORING_REQUEST", exception.getMessage());
    }

    private static ResponseEntity<ApiError> error(int status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message));
    }

    private static long offset(int page, int size) {
        if (page < 0 || size < 1 || size > 50)
            throw new IllegalArgumentException("Use page >= 0 and size 1–50.");
        return (long) page * size;
    }

    private static <T> Page<T> page(List<T> rows, int page, int size) {
        boolean more = rows.size() > size;
        return new Page<>(more ? rows.subList(0, size) : rows, page, size, more);
    }

    enum NotificationType {
        CONFIRMED_REGRESSION,
        JOB_FAILED,
        JOB_TIMED_OUT,
        DESTINATION_REJECTED,
        ADMISSION_BLOCKED
    }

    enum Severity {
        INFO,
        LOW,
        MEDIUM,
        HIGH
    }

    public record UnreadCount(long unreadCount) {}

    public record ReadCount(int markedRead) {}
}
