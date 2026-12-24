package com.crawlsight.persistence;

import com.crawlsight.compare.CrawlComparison.Change;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class AuditRegressionStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CrawlHistory history;

    public AuditRegressionStore(
            JdbcTemplate jdbc, TransactionTemplate transactions, CrawlHistory history) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.history = history;
    }

    public Optional<Claim> claim(Instant now) {
        var token = UUID.randomUUID();
        return transactions.execute(
                status -> {
                    history.fenceWrite();
                    jdbc.update(
                            """
                            UPDATE audit_regressions SET state = 'FAILED', failure_reason = 'Analysis retry limit reached.',
                                finished_at = ?, claim_id = NULL, claim_until = NULL
                            WHERE (state = 'PENDING' OR (state = 'PROCESSING' AND claim_until <= ?))
                              AND attempts >= (SELECT analysis_attempts FROM monitoring_limits)
                            """,
                            Timestamp.from(now),
                            Timestamp.from(now));
                    return jdbc
                            .query(
                                    """
                                    WITH due AS (
                                        SELECT audit_id FROM audit_regressions
                                        WHERE state = 'PENDING' OR (state = 'PROCESSING' AND claim_until <= ?)
                                        ORDER BY queued_at, audit_id LIMIT 1 FOR UPDATE SKIP LOCKED
                                    )
                                    UPDATE audit_regressions r SET state = 'PROCESSING', claim_id = ?, claim_until = ?, started_at = ?, attempts = attempts + 1
                                    FROM due WHERE r.audit_id = due.audit_id RETURNING r.audit_id
                                    """,
                                    (row, index) -> new Claim(row.getObject(1, UUID.class), token),
                                    Timestamp.from(now),
                                    token,
                                    Timestamp.from(now.plusSeconds(120)),
                                    Timestamp.from(now))
                            .stream()
                            .findFirst();
                });
    }

    public Optional<Report> baseline(UUID auditId) {
        return jdbc
                .query(
                        """
                        SELECT prior.id, prior_report.payload
                        FROM crawl_jobs current_job JOIN audit_reports current_report ON current_report.job_id = current_job.id
                        JOIN crawl_jobs prior ON prior.original_schedule_id = current_job.original_schedule_id
                        JOIN audit_reports prior_report ON prior_report.job_id = prior.id
                        WHERE current_job.id = ? AND prior.state = 'COMPLETED'
                            AND (prior.finished_at, prior.id) < (current_job.finished_at, current_job.id)
                            AND prior.destination = current_job.destination
                            AND prior.max_pages = current_job.max_pages AND prior.delay_millis = current_job.delay_millis
                            AND prior.max_discovered = current_job.max_discovered AND prior.max_pending = current_job.max_pending
                            AND prior.crawl_scope = current_job.crawl_scope
                            AND prior_report.schema_version = current_report.schema_version
                        ORDER BY prior.finished_at DESC, prior.id DESC LIMIT 1
                        """,
                        (row, index) -> new Report(row.getObject(1, UUID.class), row.getBytes(2)),
                        auditId)
                .stream()
                .findFirst();
    }

    public EvidenceLimits evidenceLimits() {
        return jdbc.queryForObject(
                "SELECT compressed_bytes, decompressed_bytes FROM monitoring_limits",
                (row, index) -> new EvidenceLimits(row.getInt(1), row.getInt(2)));
    }

    public record EvidenceLimits(int compressed, int decompressed) {}

    public void complete(Claim claim, UUID baselineId, Result result, Instant now) {
        transactions.executeWithoutResult(
                status -> {
                    history.fenceWrite();
                    if (jdbc.query(
                                    "SELECT job_id FROM audit_reports WHERE job_id = ? FOR KEY"
                                            + " SHARE",
                                    (row, index) -> row.getObject(1, UUID.class),
                                    baselineId)
                            .isEmpty()) {
                        jdbc.update(
                                """
                                UPDATE audit_regressions SET state = 'PENDING', claim_id = NULL, claim_until = NULL
                                WHERE audit_id = ? AND claim_id = ?
                                """,
                                claim.auditId(),
                                claim.token());
                        return;
                    }
                    jdbc.query("SELECT pg_advisory_xact_lock(?)", rows -> {}, 3175942443111605L);
                    byte[] evidence = result.gzip();
                    String unavailable = result.evidenceUnavailable();
                    if (evidence != null
                            && !Boolean.TRUE.equals(
                                    jdbc.queryForObject(
                                            """
                                            SELECT ? <= compressed_bytes AND ? <= evidence_bytes -
                                                (SELECT COALESCE(sum(octet_length(result_gzip)), 0) FROM audit_regressions)
                                            FROM monitoring_limits
                                            """,
                                            Boolean.class,
                                            evidence.length,
                                            evidence.length))) {
                        evidence = null;
                        unavailable = "Regression evidence storage quota reached.";
                    }
                    int updated =
                            jdbc.update(
                                    """
                                    UPDATE audit_regressions SET state = 'COMPLETED', baseline_audit_id = ?, finished_at = ?,
                                        new_count = ?, still_present_count = ?, resolved_count = ?, unverified_count = ?,
                                        confirmed_regression_count = ?, result_gzip = ?, evidence_unavailable = ?, claim_id = NULL, claim_until = NULL
                                    WHERE audit_id = ? AND claim_id = ?
                                    """,
                                    baselineId,
                                    Timestamp.from(now),
                                    result.added(),
                                    result.stillPresent(),
                                    result.resolved(),
                                    result.unverified(),
                                    result.confirmed().size(),
                                    evidence,
                                    unavailable,
                                    claim.auditId(),
                                    claim.token());
                    if (updated == 1 && !result.confirmed().isEmpty()) {
                        var severity =
                                result.confirmed().stream()
                                        .map(Change::severity)
                                        .map(AuditRegressionStore::severityRank)
                                        .mapToInt(Integer::intValue)
                                        .max()
                                        .orElse(0);
                        jdbc.update(
                                """
                                INSERT INTO crawl_notifications (event_key, type, severity, schedule_id, job_id, created_at, details)
                                SELECT ?, 'CONFIRMED_REGRESSION', ?, original_schedule_id, id, ?, jsonb_build_object(
                                    'findings', ?::jsonb, 'affectedUrls', ?::jsonb, 'baselineAuditId', ?::uuid,
                                    'confirmedCount', ?::integer, 'evidenceUnavailable', ?::text, 'evidencePath', '/api/v1/regressions/' || id)
                                FROM crawl_jobs WHERE id = ?
                                ON CONFLICT (event_key) DO NOTHING
                                """,
                                "regression:" + claim.auditId(),
                                List.of("INFO", "LOW", "MEDIUM", "HIGH").get(severity),
                                Timestamp.from(now),
                                JSON.writeValueAsString(
                                        result.confirmed().stream().limit(8).toList()),
                                JSON.writeValueAsString(
                                        result.affectedUrls().stream().limit(12).toList()),
                                baselineId,
                                result.confirmed().size(),
                                unavailable,
                                claim.auditId());
                    }
                });
    }

    public void finishWithoutComparison(Claim claim, String failure, Instant now) {
        transactions.executeWithoutResult(
                status -> {
                    history.fenceWrite();
                    jdbc.update(
                            """
                            UPDATE audit_regressions SET state = ?, failure_reason = ?, finished_at = ?,
                                claim_id = NULL, claim_until = NULL WHERE audit_id = ? AND claim_id = ?
                            """,
                            failure == null ? "NO_BASELINE" : "FAILED",
                            failure,
                            Timestamp.from(now),
                            claim.auditId(),
                            claim.token());
                });
    }

    private static int severityRank(String severity) {
        return severity == null
                ? 0
                : switch (severity) {
                    case "HIGH" -> 3;
                    case "MEDIUM" -> 2;
                    case "LOW" -> 1;
                    default -> 0;
                };
    }

    public record Claim(UUID auditId, UUID token) {}

    public record Report(UUID id, byte[] payload) {}

    public record Result(
            int added,
            int stillPresent,
            int resolved,
            int unverified,
            List<Change> confirmed,
            java.util.Set<java.net.URI> affectedUrls,
            byte[] gzip,
            String evidenceUnavailable) {}
}
