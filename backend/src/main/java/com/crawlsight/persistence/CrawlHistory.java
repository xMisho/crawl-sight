package com.crawlsight.persistence;

import com.crawlsight.api.jobs.CrawlJob;
import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.api.jobs.CrawlJobService.CrawlOptions;
import com.crawlsight.api.jobs.CrawlSchedule;
import com.crawlsight.crawler.CrawlScope;
import com.crawlsight.crawler.SiteCrawler.Progress;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class CrawlHistory {
    private static final String OWNERSHIP_QUERY =
            """
            SELECT EXISTS (
                SELECT 1 FROM pg_locks
                WHERE locktype = 'advisory' AND pid = ? AND granted
                  AND classid = (3175942443111601::bigint >> 32)::oid
                  AND objid = (3175942443111601::bigint & 4294967295)::oid
                  AND objsubid = 1
            )
            """;
    private static final long RECOVERY_GATE = 3175942443111602L;
    private static final long STORAGE_GATE = 3175942443111603L;
    private volatile Integer ownerPid;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final StorageLimits storage;

    public record StorageLimits(
            Duration retention, int maxJobs, int maxReports, long maxReportBytes) {
        public StorageLimits {
            if (retention.isZero()
                    || retention.isNegative()
                    || maxJobs < 1
                    || maxReports < 1
                    || maxReportBytes < 1) {
                throw new IllegalArgumentException("Persistent storage limits must be positive.");
            }
        }
    }

    public static final class StorageQuotaExceeded extends IllegalStateException {
        public StorageQuotaExceeded() {
            super("Persistent audit storage quota exceeded.");
        }
    }

    public CrawlHistory(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this(
                jdbc,
                transactions,
                new StorageLimits(Duration.ofDays(30), 10_000, 1000, 512L * 1024 * 1024));
    }

    public CrawlHistory(
            JdbcTemplate jdbc, TransactionTemplate transactions, StorageLimits storage) {
        this.storage = storage;
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public void completeRunning(CrawlJob job, int schemaVersion, byte[] report) {
        transactions.executeWithoutResult(
                status -> {
                    fenceWrite();
                    lockStorage();
                    var usage =
                            jdbc.queryForObject(
                                    """
                                    SELECT count(*), COALESCE(sum(octet_length(payload)), 0) FROM audit_reports
                                    """,
                                    (row, index) -> new long[] {row.getLong(1), row.getLong(2)});
                    if (usage[0] >= storage.maxReports()
                            || report.length > storage.maxReportBytes() - usage[1]) {
                        throw new StorageQuotaExceeded();
                    }
                    if (!update(job, State.RUNNING, State.RUNNING)) {
                        throw new org.springframework.dao.DataIntegrityViolationException(
                                "Expected a running job.");
                    }
                    jdbc.update(
                            "INSERT INTO audit_reports (job_id, schema_version, payload) VALUES (?,"
                                    + " ?, ?)",
                            job.id(),
                            schemaVersion,
                            report);
                    jdbc.update(
                            """
                            INSERT INTO audit_regressions (audit_id, queued_at)
                            SELECT id, finished_at FROM crawl_jobs WHERE id = ? AND original_schedule_id IS NOT NULL
                            """,
                            job.id());
                });
    }

    public boolean terminal(CrawlJob job) {
        return lifecycleWrite(() -> update(job, State.RUNNING, State.QUEUED));
    }

    public void enqueue(
            CrawlJob job, int maxPages, long delayMillis, int maxDiscovered, int maxPending) {
        enqueue(job, maxPages, delayMillis, maxDiscovered, maxPending, null);
    }

    public boolean enqueue(
            CrawlJob job,
            int maxPages,
            long delayMillis,
            int maxDiscovered,
            int maxPending,
            CrawlSchedule schedule) {
        return enqueue(job, maxPages, delayMillis, maxDiscovered, maxPending, schedule, false);
    }

    public boolean enqueue(
            CrawlJob job,
            int maxPages,
            long delayMillis,
            int maxDiscovered,
            int maxPending,
            CrawlSchedule schedule,
            boolean manualRun) {
        return enqueue(
                job, maxPages, delayMillis, maxDiscovered, maxPending, schedule, manualRun, false);
    }

    public boolean enqueue(
            CrawlJob job,
            int maxPages,
            long delayMillis,
            int maxDiscovered,
            int maxPending,
            CrawlSchedule schedule,
            boolean manualRun,
            boolean limitOrigin) {
        return enqueue(
                job,
                maxPages,
                delayMillis,
                maxDiscovered,
                maxPending,
                schedule,
                manualRun,
                limitOrigin,
                schedule == null ? CrawlScope.DEFAULT : schedule.options().scope());
    }

    public boolean enqueue(
            CrawlJob job,
            int maxPages,
            long delayMillis,
            int maxDiscovered,
            int maxPending,
            CrawlSchedule schedule,
            boolean manualRun,
            boolean limitOrigin,
            CrawlScope scope) {
        return Boolean.TRUE.equals(
                transactions.execute(
                        status -> {
                            fenceWrite();
                            if (schedule != null && !claimSchedule(schedule, job, manualRun))
                                return false;
                            lockStorage();
                            if (limitOrigin && originBusy(job.destination()))
                                throw new OriginBusy();
                            if (jdbc.queryForObject("SELECT count(*) FROM crawl_jobs", Long.class)
                                    >= storage.maxJobs()) {
                                throw new StorageQuotaExceeded();
                            }
                            insert(job, maxPages, delayMillis, maxDiscovered, maxPending, scope);
                            if (schedule != null) {
                                jdbc.update(
                                        "UPDATE crawl_jobs SET schedule_id = ?,"
                                                + " original_schedule_id = ?, scheduled_job = TRUE"
                                                + " WHERE id = ?",
                                        schedule.id(),
                                        schedule.id(),
                                        job.id());
                            }
                            return true;
                        }));
    }

    private boolean originBusy(URI url) {
        int port =
                url.getPort() >= 0
                        ? url.getPort()
                        : url.getScheme().equalsIgnoreCase("https") ? 443 : 80;
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (SELECT 1 FROM crawl_jobs j JOIN origins o ON o.id = j.origin_id
                            WHERE o.scheme = ? AND o.host = ? AND o.port = ? AND j.state IN ('QUEUED', 'RUNNING'))
                        """,
                        Boolean.class,
                        url.getScheme().toLowerCase(Locale.ROOT),
                        url.getHost().toLowerCase(Locale.ROOT),
                        port));
    }

    public static final class OriginBusy extends IllegalStateException {}

    private boolean claimSchedule(CrawlSchedule schedule, CrawlJob job, boolean manualRun) {
        var current =
                jdbc
                        .query(
                                """
                                SELECT * FROM crawl_schedules WHERE id = ? AND (? OR (enabled
                                    AND (retry_after IS NULL OR retry_after <= ?))) FOR UPDATE
                                """,
                                CrawlHistory::readSchedule,
                                schedule.id(),
                                manualRun,
                                timestamp(job.submittedAt()))
                        .stream()
                        .findFirst();
        if (current.isEmpty()
                || !current.get().equals(schedule)
                || (!manualRun && schedule.dueAt().isAfter(job.submittedAt()))) {
            return false;
        }
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (SELECT 1 FROM crawl_jobs WHERE schedule_id = ? AND state IN ('QUEUED', 'RUNNING'))
                        """,
                        Boolean.class,
                        schedule.id()))) {
            return false;
        }
        if (!manualRun
                && Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                                SELECT COALESCE(admitted_through >= ?, FALSE) OR EXISTS (SELECT 1 FROM crawl_jobs WHERE id = ?)
                                FROM crawl_schedules WHERE id = ?
                                """,
                                Boolean.class,
                                timestamp(schedule.dueAt()),
                                job.id(),
                                schedule.id()))) {
            jdbc.update(
                    """
                    UPDATE crawl_schedules SET next_run_at = ?, admitted_through = GREATEST(admitted_through, ?),
                        retry_after = NULL, last_error = NULL, blocked_since = NULL, blocked_code = NULL WHERE id = ?
                    """,
                    timestamp(schedule.nextAfter(job.submittedAt())),
                    timestamp(schedule.dueAt()),
                    schedule.id());
            return false;
        }
        if (manualRun) {
            jdbc.update(
                    "UPDATE crawl_schedules SET last_run_at = ?, last_job_id = ? WHERE id = ?",
                    timestamp(job.submittedAt()),
                    job.id(),
                    schedule.id());
            return true;
        }
        jdbc.update(
                """
                UPDATE crawl_schedules SET last_run_at = ?, last_job_id = ?, next_run_at = ?, admitted_through = ?,
                    retry_after = NULL, last_error = NULL, blocked_since = NULL, blocked_code = NULL WHERE id = ?
                """,
                timestamp(job.submittedAt()),
                job.id(),
                timestamp(schedule.nextAfter(job.submittedAt())),
                timestamp(schedule.dueAt()),
                schedule.id());
        return true;
    }

    public void createSchedule(CrawlSchedule schedule, boolean enabled, Instant createdAt) {
        jdbc.update(
                """
                INSERT INTO crawl_schedules (id, enabled, destination, max_pages, delay_millis,
                    recurrence, interval_seconds, created_at, next_run_at, crawl_scope)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """,
                schedule.id(),
                enabled,
                schedule.destination().toString(),
                schedule.options().maxPages(),
                schedule.options().delayMillis(),
                schedule.recurrence().name(),
                schedule.intervalSeconds(),
                timestamp(createdAt),
                timestamp(schedule.dueAt()),
                encodeScope(schedule.options().scope()));
    }

    public Optional<ScheduleStatus> schedule(UUID id) {
        return jdbc
                .query(
                        "SELECT * FROM crawl_schedules WHERE id = ?",
                        CrawlHistory::readScheduleStatus,
                        id)
                .stream()
                .findFirst();
    }

    public List<ScheduleStatus> schedules(int limit, long offset) {
        return jdbc.query(
                "SELECT * FROM crawl_schedules ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                CrawlHistory::readScheduleStatus,
                limit,
                offset);
    }

    public boolean createScheduleWithinQuota(
            CrawlSchedule schedule, boolean enabled, Instant now, int quota) {
        return Boolean.TRUE.equals(
                transactions.execute(
                        status -> {
                            fenceWrite();
                            lockStorage();
                            if (jdbc.queryForObject(
                                            "SELECT count(*) FROM crawl_schedules", Long.class)
                                    >= quota) return false;
                            createSchedule(schedule, enabled, now);
                            return true;
                        }));
    }

    public Optional<ScheduleStatus> editSchedule(CrawlSchedule updated, Instant explicitNextRun) {
        return transactions.execute(
                status -> {
                    fenceWrite();
                    var current =
                            jdbc
                                    .query(
                                            "SELECT * FROM crawl_schedules WHERE id = ? FOR UPDATE",
                                            CrawlHistory::readSchedule,
                                            updated.id())
                                    .stream()
                                    .findFirst();
                    if (current.isEmpty()) return Optional.empty();
                    var existing = current.get();
                    if (explicitNextRun == null
                            && (existing.recurrence() != updated.recurrence()
                                    || existing.intervalSeconds() != updated.intervalSeconds())) {
                        throw new IllegalArgumentException(
                                "Provide nextRunAt when changing the recurrence.");
                    }
                    jdbc.update(
                            """
                            UPDATE crawl_schedules SET destination = ?, max_pages = ?, delay_millis = ?, recurrence = ?,
                                interval_seconds = ?, next_run_at = ?, crawl_scope = ?::jsonb, retry_after = NULL, last_error = NULL, blocked_since = NULL, blocked_code = NULL WHERE id = ?
                            """,
                            updated.destination().toString(),
                            updated.options().maxPages(),
                            updated.options().delayMillis(),
                            updated.recurrence().name(),
                            updated.intervalSeconds(),
                            timestamp(explicitNextRun == null ? existing.dueAt() : explicitNextRun),
                            encodeScope(updated.options().scope()),
                            updated.id());
                    return schedule(updated.id());
                });
    }

    public Optional<ScheduleStatus> enableSchedule(UUID id, boolean enabled) {
        return transactions.execute(
                status -> {
                    fenceWrite();
                    if (jdbc.update(
                                    "UPDATE crawl_schedules SET enabled = ? WHERE id = ?",
                                    enabled,
                                    id)
                            == 0) {
                        return Optional.empty();
                    }
                    return schedule(id);
                });
    }

    public boolean deleteSchedule(UUID id) {
        return lifecycleWrite(
                () -> jdbc.update("DELETE FROM crawl_schedules WHERE id = ?", id) == 1);
    }

    public Optional<List<CrawlJob>> scheduleJobs(UUID id, int limit, long offset) {
        return transactions.execute(
                status -> {
                    if (jdbc.query(
                                    "SELECT id FROM crawl_schedules WHERE id = ? FOR SHARE",
                                    (row, index) -> row.getObject(1, UUID.class),
                                    id)
                            .isEmpty()) return Optional.empty();
                    return Optional.of(
                            jdbc.query(
                                    """
                                    SELECT * FROM crawl_jobs WHERE schedule_id = ?
                                    ORDER BY submitted_at DESC, id DESC LIMIT ? OFFSET ?
                                    """,
                                    CrawlHistory::readJob,
                                    id,
                                    limit,
                                    offset));
                });
    }

    public record ScheduleStatus(
            CrawlSchedule config,
            boolean enabled,
            Instant createdAt,
            Instant lastRunAt,
            UUID lastJobId,
            Instant retryAfter,
            String lastError) {}

    private static ScheduleStatus readScheduleStatus(java.sql.ResultSet row, int index)
            throws SQLException {
        return new ScheduleStatus(
                readSchedule(row, index),
                row.getBoolean("enabled"),
                instant(row.getTimestamp("created_at")),
                instant(row.getTimestamp("last_run_at")),
                row.getObject("last_job_id", UUID.class),
                instant(row.getTimestamp("retry_after")),
                row.getString("last_error"));
    }

    public List<CrawlSchedule> dueSchedules(Instant now, int limit) {
        return jdbc.query(
                """
                SELECT s.* FROM crawl_schedules s
                WHERE s.enabled AND s.next_run_at <= ? AND (s.retry_after IS NULL OR s.retry_after <= ?)
                    AND NOT EXISTS (SELECT 1 FROM crawl_jobs j
                        WHERE j.schedule_id = s.id AND j.state IN ('QUEUED', 'RUNNING'))
                ORDER BY GREATEST(s.next_run_at, s.retry_after), s.id LIMIT ?
                """,
                CrawlHistory::readSchedule,
                timestamp(now),
                timestamp(now),
                limit);
    }

    public void recordAdmissionFailure(
            CrawlSchedule schedule, Instant now, String code, String reason, boolean rejected) {
        transactions.executeWithoutResult(
                status -> {
                    fenceWrite();
                    jdbc.update(
                            """
                            WITH failed AS (
                                UPDATE crawl_schedules SET retry_after = ?, last_error = ?,
                                    blocked_since = CASE WHEN blocked_code = ? THEN blocked_since ELSE ? END,
                                    blocked_code = ?
                                WHERE id = ? AND enabled AND next_run_at = ? AND destination = ?
                                    AND max_pages = ? AND delay_millis = ? AND recurrence = ? AND interval_seconds = ? AND crawl_scope = ?::jsonb
                                    AND NOT EXISTS (SELECT 1 FROM crawl_jobs WHERE schedule_id = crawl_schedules.id
                                        AND state IN ('QUEUED', 'RUNNING'))
                                RETURNING id, blocked_since
                            ), eligible AS (
                                INSERT INTO schedule_notification_watermarks (schedule_id, code, occurrence)
                                SELECT id, ?, ? FROM failed WHERE ? OR blocked_since <= ?
                                ON CONFLICT (schedule_id, code) DO UPDATE SET occurrence = EXCLUDED.occurrence
                                WHERE schedule_notification_watermarks.occurrence < EXCLUDED.occurrence
                                RETURNING schedule_id
                            )
                            INSERT INTO crawl_notifications (event_key, type, severity, schedule_id, created_at, details)
                            SELECT ?, ?, 'MEDIUM', schedule_id, ?, jsonb_build_object(
                                'destination', ?::text, 'reason', ?::text, 'code', ?::text,
                                'schedulePath', '/api/v1/schedules/' || schedule_id)
                            FROM eligible ON CONFLICT (event_key) DO NOTHING
                            """,
                            timestamp(now.plusSeconds(60)),
                            reason,
                            code,
                            timestamp(now),
                            code,
                            schedule.id(),
                            timestamp(schedule.dueAt()),
                            schedule.destination().toString(),
                            schedule.options().maxPages(),
                            schedule.options().delayMillis(),
                            schedule.recurrence().name(),
                            schedule.intervalSeconds(),
                            encodeScope(schedule.options().scope()),
                            code,
                            timestamp(schedule.dueAt()),
                            rejected,
                            timestamp(now.minusSeconds(300)),
                            "admission:" + schedule.jobId() + ":" + code,
                            rejected ? "DESTINATION_REJECTED" : "ADMISSION_BLOCKED",
                            timestamp(now),
                            schedule.destination().toString(),
                            reason,
                            code);
                });
    }

    public List<QueuedScheduleJob> queuedScheduleJobs(Instant now, int limit) {
        return jdbc.query(
                """
                SELECT * FROM crawl_jobs WHERE scheduled_job AND state = 'QUEUED'
                    AND (recovery_after IS NULL OR recovery_after <= ?)
                ORDER BY COALESCE(recovery_after, submitted_at), id LIMIT ?
                """,
                (row, index) ->
                        new QueuedScheduleJob(
                                readJob(row, index),
                                row.getLong("delay_millis"),
                                row.getInt("recovery_attempts"),
                                row.getInt("max_discovered"),
                                row.getInt("max_pending"),
                                decodeScope(row.getString("crawl_scope"))),
                timestamp(now),
                limit);
    }

    public void deferRecovery(QueuedScheduleJob queued, Instant now, boolean validationFailed) {
        lifecycleWrite(
                () ->
                        jdbc.update(
                                """
                                UPDATE crawl_jobs SET recovery_after = ?, recovery_attempts = recovery_attempts + ?
                                WHERE id = ? AND state = 'QUEUED'
                                """,
                                timestamp(
                                        now.plusSeconds(
                                                validationFailed
                                                        ? 15L << Math.min(queued.attempts(), 4)
                                                        : 5L)),
                                validationFailed ? 1 : 0,
                                queued.job().id()));
    }

    public Optional<CrawlJob> cancelUndispatched(UUID id, Instant now) {
        lifecycleWrite(
                () ->
                        jdbc.update(
                                """
                                UPDATE crawl_jobs SET state = 'CANCELLED', finished_at = ?, reason = 'Cancellation requested.'
                                WHERE id = ? AND state = 'QUEUED'
                                """,
                                timestamp(now),
                                id));
        return find(id);
    }

    public record QueuedScheduleJob(
            CrawlJob job,
            long delayMillis,
            int attempts,
            int maxDiscovered,
            int maxPending,
            CrawlScope scope) {}

    private static CrawlSchedule readSchedule(java.sql.ResultSet row, int index)
            throws SQLException {
        return new CrawlSchedule(
                row.getObject("id", UUID.class),
                URI.create(row.getString("destination")),
                new CrawlOptions(
                        row.getInt("max_pages"),
                        row.getLong("delay_millis"),
                        decodeScope(row.getString("crawl_scope"))),
                CrawlSchedule.Recurrence.valueOf(row.getString("recurrence")),
                row.getInt("interval_seconds"),
                instant(row.getTimestamp("next_run_at")));
    }

    private static final JsonMapper SCOPE_JSON = JsonMapper.builder().build();

    private static String encodeScope(CrawlScope scope) {
        if (scope.equals(CrawlScope.DEFAULT)) return "{}";
        tools.jackson.databind.node.ObjectNode json = SCOPE_JSON.valueToTree(scope);
        if (!scope.sitemaps().enabled()) json.remove("sitemaps");
        if (scope.metadataThresholds().equals(com.crawlsight.model.MetadataThresholds.DEFAULT))
            json.remove("metadataThresholds");
        return SCOPE_JSON.writeValueAsString(json);
    }

    private static CrawlScope decodeScope(String json) {
        return SCOPE_JSON.readValue(json, CrawlScope.class);
    }

    private void insert(
            CrawlJob job,
            int maxPages,
            long delayMillis,
            int maxDiscovered,
            int maxPending,
            CrawlScope scope) {
        var url = job.destination();
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort() >= 0 ? url.getPort() : scheme.equals("https") ? 443 : 80;
        UUID website =
                jdbc.queryForObject(
                        """
                        INSERT INTO websites (id, initial_origin) VALUES (?, ?)
                        ON CONFLICT (initial_origin) DO UPDATE SET initial_origin = EXCLUDED.initial_origin
                        RETURNING id
                        """,
                        UUID.class,
                        UUID.randomUUID(),
                        scheme + "://" + host + ":" + port);
        UUID origin =
                jdbc.queryForObject(
                        """
                        INSERT INTO origins (id, website_id, scheme, host, port) VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (scheme, host, port) DO UPDATE SET host = EXCLUDED.host
                        RETURNING id
                        """,
                        UUID.class,
                        UUID.randomUUID(),
                        website,
                        scheme,
                        host,
                        port);
        jdbc.update(
                """
                INSERT INTO crawl_jobs (id, destination, state, submitted_at, started_at, finished_at,
                    origin_id, max_pages, delay_millis, max_discovered, max_pending,
                    attempted_pages, discovered_urls, pending_urls, robots_skipped, crawl_scope)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """,
                job.id(),
                url.toString(),
                job.state().name(),
                Timestamp.from(job.submittedAt()),
                timestamp(job.startedAt()),
                timestamp(job.finishedAt()),
                origin,
                maxPages,
                delayMillis,
                maxDiscovered,
                maxPending,
                job.progress().attemptedPages(),
                job.progress().discoveredUrls(),
                job.progress().pendingUrls(),
                job.progress().robotsSkipped(),
                encodeScope(scope));
    }

    public boolean update(CrawlJob job, State expected) {
        return lifecycleWrite(() -> update(job, expected, expected));
    }

    private boolean update(CrawlJob job, State first, State second) {
        return jdbc.update(
                        """
                        UPDATE crawl_jobs SET state = ?, started_at = ?, finished_at = ?, reason = ?, error_code = ?,
                          attempted_pages = ?, discovered_urls = ?, pending_urls = ?, robots_skipped = ?
                        WHERE id = ? AND state IN (?, ?)
                        """,
                        job.state().name(),
                        timestamp(job.startedAt()),
                        timestamp(job.finishedAt()),
                        job.reason(),
                        job.errorCode() == null ? null : job.errorCode().name(),
                        job.progress().attemptedPages(),
                        job.progress().discoveredUrls(),
                        job.progress().pendingUrls(),
                        job.progress().robotsSkipped(),
                        job.id(),
                        first.name(),
                        second.name())
                == 1;
    }

    public void progress(CrawlJob job) {
        lifecycleWrite(
                () ->
                        jdbc.update(
                                """
                                UPDATE crawl_jobs SET attempted_pages = ?, discovered_urls = ?, pending_urls = ?, robots_skipped = ?
                                WHERE id = ? AND state = 'RUNNING'
                                """,
                                job.progress().attemptedPages(),
                                job.progress().discoveredUrls(),
                                job.progress().pendingUrls(),
                                job.progress().robotsSkipped(),
                                job.id()));
    }

    private <T> T lifecycleWrite(java.util.function.Supplier<T> write) {
        if (ownerPid == null) return write.get();
        return transactions.execute(
                status -> {
                    fenceWrite();
                    return write.get();
                });
    }

    public boolean deleteAudit(UUID id) {
        return Boolean.TRUE.equals(
                transactions.execute(
                        status -> {
                            fenceWrite();
                            lockStorage();
                            boolean deleted =
                                    jdbc.update(
                                                    """
                                                    DELETE FROM crawl_jobs j WHERE j.id = ? AND j.state = 'COMPLETED'
                                                    AND EXISTS (SELECT 1 FROM audit_reports r WHERE r.job_id = j.id)
                                                    """,
                                                    id)
                                            == 1;
                            if (deleted) pruneUnusedOrigins();
                            return deleted;
                        }));
    }

    public void configureMonitoring(MonitoringLimits limits, Instant now) {
        transactions.executeWithoutResult(
                status -> {
                    fenceWrite();
                    jdbc.update(
                            """
                            UPDATE monitoring_limits SET notification_days = ?, notification_count = ?, notification_bytes = ?,
                                evidence_bytes = ?, compressed_bytes = ?, decompressed_bytes = ?, analysis_attempts = ?
                            """,
                            limits.notificationDays(),
                            limits.notificationCount(),
                            limits.notificationBytes(),
                            limits.evidenceBytes(),
                            limits.compressedBytes(),
                            limits.decompressedBytes(),
                            limits.analysisAttempts());
                    jdbc.query("SELECT prune_crawl_notifications(?)", rows -> {}, timestamp(now));
                    jdbc.update(
                            """
                            UPDATE audit_regressions SET result_gzip = NULL, evidence_unavailable = 'Evidence storage limit changed.'
                            WHERE octet_length(result_gzip) > ?
                            """,
                            limits.compressedBytes());
                    jdbc.update(
                            """
                            UPDATE audit_regressions r SET result_gzip = NULL, evidence_unavailable = 'Evidence storage quota was reduced.'
                            FROM (SELECT audit_id, sum(octet_length(result_gzip))
                                OVER (ORDER BY finished_at DESC, audit_id DESC) AS bytes
                                FROM audit_regressions WHERE state = 'COMPLETED' AND result_gzip IS NOT NULL) ranked
                            WHERE r.audit_id = ranked.audit_id AND ranked.bytes > ?
                            """,
                            limits.evidenceBytes());
                });
    }

    public void pruneExpired(Instant now) {
        transactions.executeWithoutResult(
                status -> {
                    fenceWrite();
                    lockStorage();
                    int removed =
                            jdbc.update(
                                    """
                                    DELETE FROM crawl_jobs WHERE id IN (
                                        SELECT j.id FROM crawl_jobs j
                                        WHERE finished_at < ? AND state IN ('COMPLETED', 'FAILED', 'CANCELLED', 'TIMED_OUT')
                                        AND NOT EXISTS (SELECT 1 FROM audit_regressions r WHERE r.audit_id = j.id
                                                          AND r.state IN ('PENDING', 'PROCESSING'))
                                        ORDER BY finished_at, j.id LIMIT 250
                                    )
                                    """,
                                    timestamp(now.minus(storage.retention())));
                    if (removed > 0) pruneUnusedOrigins();
                    jdbc.query("SELECT prune_crawl_notifications(?)", rows -> {}, timestamp(now));
                });
    }

    private void lockStorage() {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rows -> {}, STORAGE_GATE);
    }

    private void pruneUnusedOrigins() {
        jdbc.update(
                "DELETE FROM origins o WHERE NOT EXISTS (SELECT 1 FROM crawl_jobs j WHERE"
                        + " j.origin_id = o.id)");
        jdbc.update(
                "DELETE FROM websites w WHERE NOT EXISTS (SELECT 1 FROM origins o WHERE"
                        + " o.website_id = w.id)");
    }

    public Connection acquireExecutionLease() throws SQLException {
        Connection connection =
                java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection();
        try (var statement = connection.createStatement();
                var result =
                        statement.executeQuery("SELECT pg_try_advisory_lock(3175942443111601)")) {
            result.next();
            if (!result.getBoolean(1))
                throw new IllegalStateException("Another CrawlSight server owns this database.");
            int pid;
            try (var identity = connection.createStatement();
                    var rows = identity.executeQuery("SELECT pg_backend_pid()")) {
                rows.next();
                pid = rows.getInt(1);
            }
            transactions.executeWithoutResult(
                    status -> {
                        jdbc.query("SELECT pg_advisory_xact_lock(?)", rows -> {}, RECOVERY_GATE);
                        jdbc.update(
                                """
                                UPDATE crawl_jobs SET state = 'FAILED', finished_at = ?, reason = ?
                                WHERE state = 'RUNNING' OR (state = 'QUEUED' AND NOT scheduled_job)
                                """,
                                timestamp(Instant.now()),
                                "Interrupted by server restart.");
                    });
            ownerPid = pid;
            return connection;
        } catch (SQLException | RuntimeException exception) {
            try {
                releaseExecutionLease(connection);
            } catch (SQLException releaseFailure) {
                exception.addSuppressed(releaseFailure);
            }
            throw exception;
        }
    }

    void fenceWrite() {
        Integer pid = ownerPid;
        if (pid == null) return;
        // Recovery uses the exclusive form so it runs after any admitted write finishes.
        jdbc.query("SELECT pg_advisory_xact_lock_shared(?)", rows -> {}, RECOVERY_GATE);
        if (!Boolean.TRUE.equals(jdbc.queryForObject(OWNERSHIP_QUERY, Boolean.class, pid))) {
            throw new org.springframework.dao.DataAccessResourceFailureException(
                    "PostgreSQL execution ownership was lost.");
        }
    }

    public static boolean ownsExecutionLease(Connection connection) throws SQLException {
        try (var statement =
                connection.prepareStatement(
                        OWNERSHIP_QUERY.replace("pid = ?", "pid = pg_backend_pid()"))) {
            statement.setQueryTimeout(3);
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getBoolean(1);
            }
        }
    }

    public static void releaseExecutionLease(Connection connection) throws SQLException {
        try (connection;
                var statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_unlock(3175942443111601)");
        }
    }

    public Optional<CrawlJob> find(UUID id) {
        return jdbc
                .query("SELECT * FROM crawl_jobs WHERE id = ?", CrawlHistory::readJob, id)
                .stream()
                .findFirst();
    }

    public List<CrawlJob> recent() {
        return jdbc.query(
                "SELECT * FROM crawl_jobs ORDER BY submitted_at DESC, id DESC LIMIT 100",
                CrawlHistory::readJob);
    }

    public record Website(UUID id, String initialOrigin) {}

    public List<Website> auditedWebsites(int limit, long offset) {
        return jdbc.query(
                """
                SELECT w.id, w.initial_origin FROM websites w
                WHERE EXISTS (
                    SELECT 1 FROM origins o JOIN crawl_jobs j ON j.origin_id = o.id
                    JOIN audit_reports r ON r.job_id = j.id WHERE o.website_id = w.id
                )
                ORDER BY w.initial_origin, w.id LIMIT ? OFFSET ?
                """,
                (row, index) ->
                        new Website(
                                row.getObject("id", UUID.class), row.getString("initial_origin")),
                limit,
                offset);
    }

    public boolean auditedWebsiteExists(UUID websiteId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM origins o JOIN crawl_jobs j ON j.origin_id = o.id
                            JOIN audit_reports r ON r.job_id = j.id WHERE o.website_id = ?
                        )
                        """,
                        Boolean.class,
                        websiteId));
    }

    public List<CrawlJob> websiteJobs(UUID websiteId, int limit, long offset) {
        return jdbc.query(
                """
                SELECT j.* FROM origins o JOIN crawl_jobs j ON j.origin_id = o.id
                WHERE o.website_id = ? ORDER BY j.submitted_at DESC, j.id DESC LIMIT ? OFFSET ?
                """,
                CrawlHistory::readJob,
                websiteId,
                limit,
                offset);
    }

    public List<CrawlJob> trendJobs(UUID websiteId, Instant from, Instant until) {
        return jdbc.query(
                """
                SELECT j.* FROM origins o JOIN crawl_jobs j ON j.origin_id = o.id
                JOIN audit_reports r ON r.job_id = j.id
                WHERE o.website_id = ? AND j.state = 'COMPLETED' AND j.finished_at IS NOT NULL
                  AND j.finished_at >= COALESCE(?, '-infinity'::timestamptz)
                  AND j.finished_at < COALESCE(?, 'infinity'::timestamptz)
                ORDER BY j.finished_at DESC, j.id DESC LIMIT 8
                """,
                CrawlHistory::readJob,
                websiteId,
                timestamp(from),
                timestamp(until));
    }

    public Optional<UUID> latestAudit(UUID websiteId) {
        return jdbc
                .query(
                        """
                        SELECT j.id FROM origins o JOIN crawl_jobs j ON j.origin_id = o.id
                        JOIN audit_reports r ON r.job_id = j.id
                        WHERE o.website_id = ? ORDER BY j.finished_at DESC, j.id DESC LIMIT 1
                        """,
                        (row, index) -> row.getObject("id", UUID.class),
                        websiteId)
                .stream()
                .findFirst();
    }

    private static CrawlJob readJob(java.sql.ResultSet row, int index) throws SQLException {
        String code = row.getString("error_code");
        return new CrawlJob(
                row.getObject("id", UUID.class),
                URI.create(row.getString("destination")),
                State.valueOf(row.getString("state")),
                row.getTimestamp("submitted_at").toInstant(),
                instant(row.getTimestamp("started_at")),
                instant(row.getTimestamp("finished_at")),
                row.getString("reason"),
                new Progress(
                        row.getInt("attempted_pages"),
                        row.getInt("discovered_urls"),
                        row.getInt("pending_urls"),
                        row.getInt("robots_skipped")),
                row.getObject("max_pages", Integer.class),
                code == null ? null : CrawlJob.ErrorCode.valueOf(code));
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    public Optional<byte[]> report(UUID id) {
        return jdbc
                .query(
                        "SELECT payload FROM audit_reports WHERE job_id = ?",
                        (rs, row) -> rs.getBytes(1),
                        id)
                .stream()
                .findFirst();
    }
}
