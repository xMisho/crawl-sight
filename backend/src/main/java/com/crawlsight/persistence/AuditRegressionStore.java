package com.crawlsight.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class AuditRegressionStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CrawlHistory history;

    public AuditRegressionStore(JdbcTemplate jdbc, TransactionTemplate transactions, CrawlHistory history) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.history = history;
    }

    public Optional<Claim> claim(Instant now) {
        var token = UUID.randomUUID();
        return transactions.execute(status -> {
            history.fenceWrite();
            return jdbc.query("""
                    WITH due AS (
                        SELECT audit_id FROM audit_regressions
                        WHERE state = 'PENDING' OR (state = 'PROCESSING' AND claim_until <= ?)
                        ORDER BY queued_at, audit_id LIMIT 1 FOR UPDATE SKIP LOCKED
                    )
                    UPDATE audit_regressions r SET state = 'PROCESSING', claim_id = ?, claim_until = ?, started_at = ?
                    FROM due WHERE r.audit_id = due.audit_id RETURNING r.audit_id
                    """, (row, index) -> new Claim(row.getObject(1, UUID.class), token),
                    Timestamp.from(now), token, Timestamp.from(now.plusSeconds(120)), Timestamp.from(now))
                    .stream().findFirst();
        });
    }

    public Optional<Report> baseline(UUID auditId) {
        return jdbc.query("""
                SELECT prior.id, prior_report.payload
                FROM crawl_jobs current_job JOIN audit_reports current_report ON current_report.job_id = current_job.id
                JOIN crawl_jobs prior ON prior.original_schedule_id = current_job.original_schedule_id
                JOIN audit_reports prior_report ON prior_report.job_id = prior.id
                WHERE current_job.id = ? AND prior.state = 'COMPLETED'
                    AND (prior.finished_at, prior.id) < (current_job.finished_at, current_job.id)
                    AND prior.destination = current_job.destination
                    AND prior.max_pages = current_job.max_pages AND prior.delay_millis = current_job.delay_millis
                    AND prior.max_discovered = current_job.max_discovered AND prior.max_pending = current_job.max_pending
                    AND prior_report.schema_version = current_report.schema_version
                ORDER BY prior.finished_at DESC, prior.id DESC LIMIT 1
                """, (row, index) -> new Report(row.getObject(1, UUID.class), row.getBytes(2)), auditId)
                .stream().findFirst();
    }

    public void complete(Claim claim, UUID baselineId, Result result, Instant now) {
        transactions.executeWithoutResult(status -> {
            history.fenceWrite();
            if (jdbc.query("SELECT job_id FROM audit_reports WHERE job_id = ? FOR KEY SHARE",
                    (row, index) -> row.getObject(1, UUID.class), baselineId).isEmpty()) {
                jdbc.update("""
                        UPDATE audit_regressions SET state = 'PENDING', claim_id = NULL, claim_until = NULL
                        WHERE audit_id = ? AND claim_id = ?
                        """, claim.auditId(), claim.token());
                return;
            }
            jdbc.update("""
                    UPDATE audit_regressions SET state = 'COMPLETED', baseline_audit_id = ?, finished_at = ?,
                        new_count = ?, still_present_count = ?, resolved_count = ?, unverified_count = ?,
                        confirmed_regression_count = ?, result_gzip = ?, claim_id = NULL, claim_until = NULL
                    WHERE audit_id = ? AND claim_id = ?
                    """, baselineId, Timestamp.from(now), result.added(), result.stillPresent(), result.resolved(),
                    result.unverified(), result.confirmed(), result.gzip(), claim.auditId(), claim.token());
        });
    }

    public void finishWithoutComparison(Claim claim, String failure, Instant now) {
        transactions.executeWithoutResult(status -> {
            history.fenceWrite();
            jdbc.update("""
                    UPDATE audit_regressions SET state = ?, failure_reason = ?, finished_at = ?,
                        claim_id = NULL, claim_until = NULL WHERE audit_id = ? AND claim_id = ?
                    """, failure == null ? "NO_BASELINE" : "FAILED", failure, Timestamp.from(now),
                    claim.auditId(), claim.token());
        });
    }

    public record Claim(UUID auditId, UUID token) {}
    public record Report(UUID id, byte[] payload) {}
    public record Result(int added, int stillPresent, int resolved, int unverified, int confirmed, byte[] gzip) {}
}
