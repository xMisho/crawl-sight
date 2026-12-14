package com.crawlsight.persistence;

import com.crawlsight.api.jobs.CrawlJob;
import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.crawler.SiteCrawler.Progress;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.sql.Timestamp;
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

    public void complete(CrawlJob job, int maxPages, long delayMillis, int maxDiscovered, int maxPending,
                         int schemaVersion, byte[] report) {
        if (job.state() != State.COMPLETED) throw new IllegalArgumentException("Expected a completed job.");
        var url = job.destination();
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort() >= 0 ? url.getPort() : scheme.equals("https") ? 443 : 80;
        transactions.executeWithoutResult(status -> {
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
                    Timestamp.from(job.startedAt()), Timestamp.from(job.finishedAt()), origin,
                    maxPages, delayMillis, maxDiscovered, maxPending, job.progress().attemptedPages(),
                    job.progress().discoveredUrls(), job.progress().pendingUrls(), job.progress().robotsSkipped());
            jdbc.update("INSERT INTO audit_reports (job_id, schema_version, payload) VALUES (?, ?, ?)",
                    job.id(), schemaVersion, report);
        });
    }

    public Optional<CrawlJob> find(UUID id) {
        return jdbc.query("""
                SELECT j.* FROM crawl_jobs j JOIN audit_reports r ON r.job_id = j.id WHERE j.id = ?
                """, (rs, row) -> new CrawlJob(id, URI.create(rs.getString("destination")),
                State.valueOf(rs.getString("state")), rs.getTimestamp("submitted_at").toInstant(),
                rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("finished_at").toInstant(),
                rs.getString("reason"), new Progress(rs.getInt("attempted_pages"), rs.getInt("discovered_urls"),
                rs.getInt("pending_urls"), rs.getInt("robots_skipped"))), id).stream().findFirst();
    }

    public Optional<byte[]> report(UUID id) {
        return jdbc.query("SELECT payload FROM audit_reports WHERE job_id = ?",
                (rs, row) -> rs.getBytes(1), id).stream().findFirst();
    }
}
