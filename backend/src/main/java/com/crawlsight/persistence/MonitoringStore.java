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
    private static final String REGRESSION_FIELDS =
            """
            r.audit_id, r.baseline_audit_id, r.state, r.queued_at, r.started_at, r.finished_at,
            r.new_count, r.still_present_count, r.resolved_count, r.unverified_count,
            r.confirmed_regression_count, r.failure_reason, r.evidence_unavailable, j.original_schedule_id, j.destination
            """;
    private static final String REGRESSION_FROM =
            " FROM audit_regressions r JOIN crawl_jobs j ON j.id = r.audit_id ";
    private final JdbcTemplate jdbc;

    public MonitoringStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Notification> notifications(
            Boolean unread, String type, String severity, UUID scheduleId, int limit, long offset) {
        return jdbc.query(
                """
                SELECT * FROM crawl_notifications
                WHERE (?::boolean IS NULL OR (read_at IS NULL) = ?)
                  AND (?::text IS NULL OR type = ?)
                  AND (?::text IS NULL OR severity = ?)
                  AND (?::uuid IS NULL OR schedule_id = ?)
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """,
                MonitoringStore::notification,
                unread,
                unread,
                type,
                type,
                severity,
                severity,
                scheduleId,
                scheduleId,
                limit,
                offset);
    }

    public long unreadCount() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM crawl_notifications WHERE read_at IS NULL", Long.class);
    }

    public Optional<Notification> markRead(UUID id) {
        return jdbc
                .query(
                        """
                        UPDATE crawl_notifications SET read_at = COALESCE(read_at, now()) WHERE id = ? RETURNING *
                        """,
                        MonitoringStore::notification,
                        id)
                .stream()
                .findFirst();
    }

    public int markAllRead() {
        return jdbc.update("UPDATE crawl_notifications SET read_at = now() WHERE read_at IS NULL");
    }

    public List<Regression> regressions(UUID scheduleId, int limit, long offset) {
        return jdbc.query(
                "SELECT "
                        + REGRESSION_FIELDS
                        + REGRESSION_FROM
                        + """
                        WHERE (?::uuid IS NULL OR j.original_schedule_id = ?)
                        ORDER BY r.queued_at DESC, r.audit_id DESC LIMIT ? OFFSET ?
                        """,
                MonitoringStore::regression,
                scheduleId,
                scheduleId,
                limit,
                offset);
    }

    public Optional<RegressionDetail> regression(UUID id) {
        return jdbc
                .query(
                        "SELECT "
                                + REGRESSION_FIELDS
                                + """
                                , CASE WHEN octet_length(r.result_gzip) <= limits.compressed_bytes THEN r.result_gzip END AS bounded_gzip,
                                r.result_gzip IS NOT NULL AS has_evidence, limits.decompressed_bytes
                                """
                                + REGRESSION_FROM
                                + " CROSS JOIN monitoring_limits limits WHERE r.audit_id = ?",
                        (row, index) -> {
                            var summary = regression(row, index);
                            var bytes = row.getBytes("bounded_gzip");
                            var evidence = evidence(bytes, row.getInt("decompressed_bytes"));
                            String unavailable = summary.evidenceUnavailable();
                            if (row.getBoolean("has_evidence") && evidence == null) {
                                unavailable =
                                        "Stored evidence exceeds the current limit or could not be"
                                                + " read.";
                            }
                            return new RegressionDetail(summary, evidence, unavailable);
                        },
                        id)
                .stream()
                .findFirst();
    }

    private static JsonNode evidence(byte[] compressed, int limit) {
        if (compressed == null) return null;
        try (var input = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] decoded = input.readNBytes(limit + 1);
            return decoded.length <= limit ? JSON.readTree(decoded) : null;
        } catch (IOException | tools.jackson.core.JacksonException exception) {
            return null;
        }
    }

    private static Notification notification(ResultSet row, int index) throws SQLException {
        return new Notification(
                row.getObject("id", UUID.class),
                row.getString("type"),
                row.getString("severity"),
                row.getObject("schedule_id", UUID.class),
                row.getObject("job_id", UUID.class),
                instant(row, "created_at"),
                instant(row, "read_at"),
                JSON.readTree(row.getString("details")));
    }

    private static Regression regression(ResultSet row, int index) throws SQLException {
        return new Regression(
                row.getObject("audit_id", UUID.class),
                row.getObject("baseline_audit_id", UUID.class),
                row.getObject("original_schedule_id", UUID.class),
                row.getString("destination"),
                row.getString("state"),
                instant(row, "queued_at"),
                instant(row, "started_at"),
                instant(row, "finished_at"),
                row.getObject("new_count", Integer.class),
                row.getObject("still_present_count", Integer.class),
                row.getObject("resolved_count", Integer.class),
                row.getObject("unverified_count", Integer.class),
                row.getObject("confirmed_regression_count", Integer.class),
                row.getString("failure_reason"),
                row.getString("evidence_unavailable"));
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        var timestamp = row.getTimestamp(field);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record Notification(
            UUID id,
            String type,
            String severity,
            UUID scheduleId,
            UUID jobId,
            Instant createdAt,
            Instant readAt,
            JsonNode details) {}

    public record Regression(
            UUID auditId,
            UUID baselineAuditId,
            UUID scheduleId,
            String destination,
            String state,
            Instant queuedAt,
            Instant startedAt,
            Instant finishedAt,
            Integer newCount,
            Integer stillPresentCount,
            Integer resolvedCount,
            Integer unverifiedCount,
            Integer confirmedRegressionCount,
            String failureReason,
            String evidenceUnavailable) {}

    public record RegressionDetail(
            Regression summary, JsonNode evidence, String evidenceUnavailable) {}
}
