package com.crawlsight.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

public final class MonitoringStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REGRESSIONS = """
            SELECT r.*, j.original_schedule_id, j.destination FROM audit_regressions r JOIN crawl_jobs j ON j.id = r.audit_id
            """;
    private final JdbcTemplate jdbc;

    public MonitoringStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Notification> notifications(Boolean unread, String type, String severity, UUID scheduleId,
                                            int limit, long offset) {
        return jdbc.query("""
                SELECT * FROM crawl_notifications
                WHERE (?::boolean IS NULL OR (read_at IS NULL) = ?)
                  AND (?::text IS NULL OR type = ?)
                  AND (?::text IS NULL OR severity = ?)
                  AND (?::uuid IS NULL OR schedule_id = ?)
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, MonitoringStore::notification, unread, unread, type, type, severity, severity,
                scheduleId, scheduleId, limit, offset);
    }

    public long unreadCount() {
        return jdbc.queryForObject("SELECT count(*) FROM crawl_notifications WHERE read_at IS NULL", Long.class);
    }

    public Optional<Notification> markRead(UUID id) {
        return jdbc.query("""
                UPDATE crawl_notifications SET read_at = COALESCE(read_at, now()) WHERE id = ? RETURNING *
                """, MonitoringStore::notification, id).stream().findFirst();
    }

    public int markAllRead() {
        return jdbc.update("UPDATE crawl_notifications SET read_at = now() WHERE read_at IS NULL");
    }

    public List<Regression> regressions(UUID scheduleId, int limit, long offset) {
        return jdbc.query(REGRESSIONS + """
                WHERE (?::uuid IS NULL OR j.original_schedule_id = ?)
                ORDER BY r.queued_at DESC, r.audit_id DESC LIMIT ? OFFSET ?
                """, MonitoringStore::regression, scheduleId, scheduleId, limit, offset);
    }

    public Optional<RegressionDetail> regression(UUID id) {
        return jdbc.query(REGRESSIONS + " WHERE r.audit_id = ?", (row, index) ->
                new RegressionDetail(regression(row, index), evidence(row.getBytes("result_gzip"))), id)
                .stream().findFirst();
    }

    private static JsonNode evidence(byte[] compressed) throws SQLException {
        if (compressed == null) return null;
        try (var input = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return JSON.readTree(input);
        } catch (IOException exception) {
            throw new SQLException("Stored regression evidence could not be read.", exception);
        }
    }

    private static Notification notification(ResultSet row, int index) throws SQLException {
        return new Notification(row.getObject("id", UUID.class), row.getString("type"), row.getString("severity"),
                row.getObject("schedule_id", UUID.class), row.getObject("job_id", UUID.class),
                instant(row, "created_at"), instant(row, "read_at"), JSON.readTree(row.getString("details")));
    }

    private static Regression regression(ResultSet row, int index) throws SQLException {
        return new Regression(row.getObject("audit_id", UUID.class), row.getObject("baseline_audit_id", UUID.class),
                row.getObject("original_schedule_id", UUID.class), row.getString("destination"), row.getString("state"),
                instant(row, "queued_at"),
                instant(row, "started_at"), instant(row, "finished_at"), row.getObject("new_count", Integer.class),
                row.getObject("still_present_count", Integer.class), row.getObject("resolved_count", Integer.class),
                row.getObject("unverified_count", Integer.class), row.getObject("confirmed_regression_count", Integer.class),
                row.getString("failure_reason"));
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        var timestamp = row.getTimestamp(field);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record Notification(UUID id, String type, String severity, UUID scheduleId, UUID jobId,
                               Instant createdAt, Instant readAt, JsonNode details) {}
    public record Regression(UUID auditId, UUID baselineAuditId, UUID scheduleId, String destination, String state, Instant queuedAt,
                             Instant startedAt, Instant finishedAt, Integer newCount, Integer stillPresentCount,
                             Integer resolvedCount, Integer unverifiedCount, Integer confirmedRegressionCount,
                             String failureReason) {}
    public record RegressionDetail(Regression summary, JsonNode evidence) {}
}
