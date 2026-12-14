package com.crawlsight.persistence;

import com.crawlsight.api.jobs.CrawlJob;
import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.crawler.SiteCrawler.Progress;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.sql.Timestamp;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class CrawlHistory {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public CrawlHistory(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public void completeRunning(CrawlJob job, int schemaVersion, byte[] report) {
        transactions.executeWithoutResult(status -> {
            if (!update(job, State.RUNNING)) throw new IllegalStateException("Expected a running job.");
            jdbc.update("INSERT INTO audit_reports (job_id, schema_version, payload) VALUES (?, ?, ?)",
                    job.id(), schemaVersion, report);
        });
    }

    public void terminal(CrawlJob job) {
        update(job, State.RUNNING, State.QUEUED);
    }

    public void enqueue(CrawlJob job, int maxPages, long delayMillis, int maxDiscovered, int maxPending) {
        transactions.executeWithoutResult(status -> insert(job, maxPages, delayMillis, maxDiscovered, maxPending));
    }

    private void insert(CrawlJob job, int maxPages, long delayMillis, int maxDiscovered, int maxPending) {
        var url = job.destination();
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort() >= 0 ? url.getPort() : scheme.equals("https") ? 443 : 80;
        UUID website = jdbc.queryForObject("""
                INSERT INTO websites (id, initial_origin) VALUES (?, ?)
                ON CONFLICT (initial_origin) DO UPDATE SET initial_origin = EXCLUDED.initial_origin
                RETURNING id
                """, UUID.class, UUID.randomUUID(), scheme + "://" + host + ":" + port);
        UUID origin = jdbc.queryForObject("""
                INSERT INTO origins (id, website_id, scheme, host, port) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (scheme, host, port) DO UPDATE SET host = EXCLUDED.host
                RETURNING id
                """, UUID.class, UUID.randomUUID(), website, scheme, host, port);
        jdbc.update("""
                INSERT INTO crawl_jobs (id, destination, state, submitted_at, started_at, finished_at,
                    origin_id, max_pages, delay_millis, max_discovered, max_pending,
                    attempted_pages, discovered_urls, pending_urls, robots_skipped)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, job.id(), url.toString(), job.state().name(), Timestamp.from(job.submittedAt()),
                timestamp(job.startedAt()), timestamp(job.finishedAt()), origin,
                maxPages, delayMillis, maxDiscovered, maxPending, job.progress().attemptedPages(),
                job.progress().discoveredUrls(), job.progress().pendingUrls(), job.progress().robotsSkipped());
    }

    public boolean update(CrawlJob job, State expected) {
        return update(job, expected, expected);
    }

    private boolean update(CrawlJob job, State first, State second) {
        return jdbc.update("""
                UPDATE crawl_jobs SET state = ?, started_at = ?, finished_at = ?, reason = ?,
                  attempted_pages = ?, discovered_urls = ?, pending_urls = ?, robots_skipped = ?
                WHERE id = ? AND state IN (?, ?)
                """, job.state().name(), timestamp(job.startedAt()), timestamp(job.finishedAt()), job.reason(),
                job.progress().attemptedPages(), job.progress().discoveredUrls(),
                job.progress().pendingUrls(), job.progress().robotsSkipped(), job.id(), first.name(), second.name()) == 1;
    }

    public void progress(CrawlJob job) {
        jdbc.update("""
                UPDATE crawl_jobs SET attempted_pages = ?, discovered_urls = ?, pending_urls = ?, robots_skipped = ?
                WHERE id = ? AND state = 'RUNNING'
                """, job.progress().attemptedPages(), job.progress().discoveredUrls(),
                job.progress().pendingUrls(), job.progress().robotsSkipped(), job.id());
    }

    public Connection acquireExecutionLease() throws SQLException {
        Connection connection = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection();
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT pg_try_advisory_lock(3175942443111601)")) {
            result.next();
            if (!result.getBoolean(1)) throw new IllegalStateException("Another CrawlSight server owns this database.");
            jdbc.update("""
                    UPDATE crawl_jobs SET state = 'FAILED', finished_at = ?, reason = ?
                    WHERE state IN ('QUEUED', 'RUNNING')
                    """, timestamp(Instant.now()), "Interrupted by server restart.");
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

    public static void releaseExecutionLease(Connection connection) throws SQLException {
        try (connection; var statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_unlock(3175942443111601)");
        }
    }

    public Optional<CrawlJob> find(UUID id) {
        return jdbc.query("SELECT * FROM crawl_jobs WHERE id = ?", CrawlHistory::readJob, id).stream().findFirst();
    }

    public List<CrawlJob> recent() {
        return jdbc.query("SELECT * FROM crawl_jobs ORDER BY submitted_at DESC, id DESC LIMIT 100",
                CrawlHistory::readJob);
    }

    private static CrawlJob readJob(java.sql.ResultSet row, int index) throws SQLException {
        return new CrawlJob(row.getObject("id", UUID.class), URI.create(row.getString("destination")),
                State.valueOf(row.getString("state")), row.getTimestamp("submitted_at").toInstant(),
                instant(row.getTimestamp("started_at")), instant(row.getTimestamp("finished_at")),
                row.getString("reason"), new Progress(row.getInt("attempted_pages"), row.getInt("discovered_urls"),
                row.getInt("pending_urls"), row.getInt("robots_skipped")));
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    public Optional<byte[]> report(UUID id) {
        return jdbc.query("SELECT payload FROM audit_reports WHERE job_id = ?",
                (rs, row) -> rs.getBytes(1), id).stream().findFirst();
    }
}
