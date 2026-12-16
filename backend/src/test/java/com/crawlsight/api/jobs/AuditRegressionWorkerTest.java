package com.crawlsight.api.jobs;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.SiteCrawler.Progress;
import com.crawlsight.persistence.AuditRegressionStore;
import com.crawlsight.persistence.CrawlHistory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

class AuditRegressionWorkerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant START = Instant.parse("2026-12-16T10:00:00Z");
    private static final URI URL = URI.create("https://example.test/");

    @Test
    void newFindingsRequireBaselineEvidenceBeforeCountingAsConfirmed() {
        var comparison = CrawlComparison.standard();
        var finding = JSON.readTree(report(true, true));
        var confirmed = comparison.analyzeRegression(JSON.readTree(report(true, false)), finding);
        assertEquals(CrawlComparison.Status.NEW, confirmed.comparison().changes().getFirst().status());
        assertEquals(1, confirmed.confirmedRegressionKeys().size());
        var inconclusive = comparison.analyzeRegression(JSON.readTree(report(false, false)), finding);
        assertEquals(CrawlComparison.Status.NEW, inconclusive.comparison().changes().getFirst().status());
        assertTrue(inconclusive.confirmedRegressionKeys().isEmpty());
        var resolution = comparison.analyzeRegression(finding, JSON.readTree(report(false, false)));
        assertEquals(CrawlComparison.Status.UNVERIFIED, resolution.comparison().changes().getFirst().status());
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void restoresExpiredClaimsAndSelectsPreviousRetainedComparableReport() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
            var history = new CrawlHistory(jdbc, transactions);
            var store = new AuditRegressionStore(jdbc, transactions, history);
            UUID schedule = UUID.randomUUID();
            history.createSchedule(config(schedule, URL, 20, START), true, START);
            UUID baseline = complete(history, schedule, START, report(true, false));
            assertEquals("PENDING", state(jdbc, baseline));
            tick(store, history, START.plusSeconds(5));
            assertEquals("NO_BASELINE", state(jdbc, baseline));

            var changed = START.plusSeconds(900);
            history.editSchedule(config(schedule, URL.resolve("/other"), 10, changed), changed).orElseThrow();
            UUID incompatible = complete(history, schedule, changed, report(true, false));
            tick(store, history, changed.plusSeconds(5));
            assertEquals("NO_BASELINE", state(jdbc, incompatible));

            var removed = changed.plusSeconds(900);
            history.editSchedule(config(schedule, URL, 20, removed), removed).orElseThrow();
            UUID deleted = complete(history, schedule, removed, report(true, false));
            assertTrue(history.deleteAudit(deleted));
            assertNull(state(jdbc, deleted));

            var due = removed.plusSeconds(900);
            UUID current = complete(history, schedule, due, report(true, true));
            assertEquals(baseline, store.baseline(current).orElseThrow().id());
            // A claimant disappears after committing its lease.
            var old = store.claim(due.plusSeconds(5)).orElseThrow();
            assertEquals(current, old.auditId());
            assertTrue(store.claim(due.plusSeconds(6)).isEmpty());
            jdbc.execute("ALTER TABLE audit_regressions ADD CHECK (state <> 'COMPLETED')");
            assertThrows(DataAccessException.class, () -> tick(store, history, due.plusSeconds(126)));
            assertEquals("PROCESSING", state(jdbc, current));
            String check = jdbc.queryForObject("""
                    SELECT conname FROM pg_constraint WHERE conrelid = 'audit_regressions'::regclass
                        AND pg_get_constraintdef(oid) LIKE '%<>%COMPLETED%'
                    """, String.class);
            jdbc.execute("ALTER TABLE audit_regressions DROP CONSTRAINT " + check);
            tick(store, history, due.plusSeconds(247));
            assertEquals("COMPLETED", state(jdbc, current));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT confirmed_regression_count FROM audit_regressions WHERE audit_id = ?
                    """, Integer.class, current));
            store.finishWithoutComparison(old, "Stale worker.", due.plusSeconds(248));
            assertEquals("COMPLETED", state(jdbc, current));
            assertTrue(history.deleteAudit(baseline));
            byte[] bytes = jdbc.queryForObject("SELECT result_gzip FROM audit_regressions WHERE audit_id = ?", byte[].class, current);
            try (var evidence = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                assertEquals("Healthy title", JSON.readTree(evidence).at("/before/coverage/urls/0/html/title").asString());
            }
        }
    }

    private static CrawlSchedule config(UUID id, URI url, int pages, Instant due) {
        return new CrawlSchedule(id, url, new CrawlJobService.CrawlOptions(pages, 100),
                CrawlSchedule.Recurrence.CUSTOM, 900, due);
    }

    private static UUID complete(CrawlHistory history, UUID scheduleId, Instant now, byte[] report) {
        var schedule = history.schedule(scheduleId).orElseThrow().config();
        var job = new CrawlJob(schedule.jobId(), schedule.destination(), CrawlJob.State.QUEUED, now,
                null, null, null, new Progress(0, 0, 0, 0), schedule.options().maxPages());
        assertTrue(history.enqueue(job, schedule.options().maxPages(), 100, 1000, 250, schedule));
        assertTrue(history.update(job.snapshot(CrawlJob.State.RUNNING, now, null, null, job.progress()), CrawlJob.State.QUEUED));
        history.completeRunning(job.snapshot(CrawlJob.State.COMPLETED, now, now.plusSeconds(1), null, job.progress()), 1, report);
        return job.id();
    }

    private static void tick(AuditRegressionStore store, CrawlHistory history, Instant now) throws Exception {
        try (var worker = new AuditRegressionWorker(store, history, Clock.fixed(now, ZoneOffset.UTC))) {
            worker.tick();
        }
    }

    private static String state(JdbcTemplate jdbc, UUID id) {
        return jdbc.query("SELECT state FROM audit_regressions WHERE audit_id = ?",
                (row, index) -> row.getString(1), id).stream().findFirst().orElse(null);
    }

    private static byte[] report(boolean fetched, boolean missingTitle) {
        String finding = missingTitle ? """
                {"key":{"rule":"MISSING_PAGE_TITLE","source":"https://example.test/","target":"","qualifier":""},
                 "message":"Missing page title","severity":"MEDIUM"}
                """ : "";
        String coverage = fetched ? """
                {"url":"https://example.test/","state":"FETCHED","statusCode":200,"html":{"title":"%s"}}
                """.formatted(missingTitle ? "" : "Healthy title") : "";
        return """
                {"schemaVersion":1,"startUrl":"https://example.test/","findings":[%s],"coverage":{"urls":[%s]}}
                """.formatted(finding, coverage).getBytes(StandardCharsets.UTF_8);
    }
}
