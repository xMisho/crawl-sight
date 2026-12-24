package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.*;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.SiteCrawler.Progress;
import com.crawlsight.persistence.AuditRegressionStore;
import com.crawlsight.persistence.CrawlHistory;
import com.crawlsight.persistence.MonitoringStore;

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
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

class AuditRegressionWorkerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant START = Instant.parse("2026-12-16T10:00:00Z");
    private static final URI URL = URI.create("https://example.test/");

    @Test
    void newFindingsRequireBaselineEvidenceBeforeCountingAsConfirmed() {
        var comparison = CrawlComparison.standard();
        var finding = JSON.readTree(report(true, true));
        var confirmed = comparison.analyzeRegression(JSON.readTree(report(true, false)), finding);
        assertEquals(
                CrawlComparison.Status.NEW, confirmed.comparison().changes().getFirst().status());
        assertEquals(1, confirmed.confirmedRegressionKeys().size());
        var inconclusive =
                comparison.analyzeRegression(JSON.readTree(report(false, false)), finding);
        assertEquals(
                CrawlComparison.Status.NEW,
                inconclusive.comparison().changes().getFirst().status());
        assertTrue(inconclusive.confirmedRegressionKeys().isEmpty());
        var resolution = comparison.analyzeRegression(finding, JSON.readTree(report(false, false)));
        assertEquals(
                CrawlComparison.Status.UNVERIFIED,
                resolution.comparison().changes().getFirst().status());
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void restoresExpiredClaimsAndSelectsPreviousRetainedComparableReport() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var source =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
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
            var scope =
                    new com.crawlsight.crawler.CrawlScope(
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            false,
                            0,
                            null,
                            new com.crawlsight.crawler.SitemapDiscovery.Options(true, List.of()));
            var scoped =
                    new CrawlSchedule(
                            schedule,
                            URL,
                            new CrawlJobService.CrawlOptions(20, 100, scope),
                            CrawlSchedule.Recurrence.CUSTOM,
                            900,
                            changed);
            history.editSchedule(scoped, changed).orElseThrow();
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
            jdbc.execute(
                    """
                    ALTER TABLE crawl_notifications ADD CONSTRAINT force_notification_failure
                    CHECK (type <> 'CONFIRMED_REGRESSION')
                    """);
            assertThrows(
                    DataAccessException.class, () -> tick(store, history, due.plusSeconds(126)));
            assertEquals("PROCESSING", state(jdbc, current));
            assertEquals(0L, new MonitoringStore(jdbc).unreadCount());
            jdbc.execute(
                    "ALTER TABLE crawl_notifications DROP CONSTRAINT force_notification_failure");
            tick(store, history, due.plusSeconds(247));
            assertEquals("COMPLETED", state(jdbc, current));
            assertEquals(
                    1,
                    jdbc.queryForObject(
                            """
                            SELECT confirmed_regression_count FROM audit_regressions WHERE audit_id = ?
                            """,
                            Integer.class,
                            current));
            store.finishWithoutComparison(old, "Stale worker.", due.plusSeconds(248));
            assertEquals("COMPLETED", state(jdbc, current));
            var monitoring = new MonitoringStore(jdbc);
            var alerts =
                    monitoring.notifications(
                            true, "CONFIRMED_REGRESSION", "MEDIUM", schedule, 20, 0);
            assertEquals(1, alerts.size());
            assertEquals(current, alerts.getFirst().jobId());
            assertEquals(
                    "MISSING_PAGE_TITLE",
                    alerts.getFirst().details().at("/findings/0/key/rule").asString());
            assertEquals(
                    "/api/v1/regressions/" + current,
                    alerts.getFirst().details().path("evidencePath").asString());
            assertEquals(
                    URL.toString(), alerts.getFirst().details().at("/affectedUrls/0").asString());
            assertEquals(
                    baseline,
                    monitoring.regression(current).orElseThrow().summary().baselineAuditId());
            assertNotNull(monitoring.markRead(alerts.getFirst().id()).orElseThrow().readAt());
            assertEquals(0L, new MonitoringStore(jdbc).unreadCount());
            assertEquals(1, monitoring.notifications(false, null, null, null, 1, 0).size());
            assertTrue(history.deleteAudit(baseline));
            byte[] bytes =
                    jdbc.queryForObject(
                            "SELECT result_gzip FROM audit_regressions WHERE audit_id = ?",
                            byte[].class,
                            current);
            try (var evidence = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                assertEquals(
                        "Healthy title",
                        JSON.readTree(evidence)
                                .at("/before/coverage/urls/0/html/title")
                                .asString());
            }
            var incompleteAt = due.plusSeconds(900);
            complete(history, schedule, incompleteAt, report(false, false));
            tick(store, history, incompleteAt.plusSeconds(5));
            var finalAt = incompleteAt.plusSeconds(900);
            UUID uncertain = complete(history, schedule, finalAt, report(true, true));
            tick(store, history, finalAt.plusSeconds(5));
            var uncertainSummary = monitoring.regression(uncertain).orElseThrow().summary();
            assertEquals(1, uncertainSummary.newCount());
            assertEquals(0, uncertainSummary.confirmedRegressionCount());
            assertEquals(0L, monitoring.unreadCount());

            var healthyAt = finalAt.plusSeconds(900);
            complete(history, schedule, healthyAt, report(true, false));
            tick(store, history, healthyAt.plusSeconds(5));
            history.configureMonitoring(
                    new com.crawlsight.persistence.MonitoringLimits(
                            30, 10000, 65536, 1024, 1024, 32, 2),
                    healthyAt.plusSeconds(6));
            var oversizedAt = healthyAt.plusSeconds(900);
            UUID oversized = complete(history, schedule, oversizedAt, report(true, true));
            tick(store, history, oversizedAt.plusSeconds(5));
            var stored = monitoring.regression(oversized).orElseThrow();
            assertEquals("COMPLETED", stored.summary().state());
            assertEquals(1, stored.summary().confirmedRegressionCount());
            assertNull(stored.evidence());
            assertNotNull(stored.evidenceUnavailable());
            assertEquals(1L, monitoring.unreadCount());

            var abandonedAt = oversizedAt.plusSeconds(900);
            UUID abandoned = complete(history, schedule, abandonedAt, report(true, false));
            assertEquals(
                    abandoned, store.claim(abandonedAt.plusSeconds(5)).orElseThrow().auditId());
            assertEquals(
                    abandoned, store.claim(abandonedAt.plusSeconds(126)).orElseThrow().auditId());
            assertTrue(store.claim(abandonedAt.plusSeconds(247)).isEmpty());
            assertEquals("FAILED", state(jdbc, abandoned));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void alertsOnceOnScheduledFailuresAndOnlyAfterPersistentAdmissionPressure() {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var source =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            var history =
                    new CrawlHistory(
                            jdbc,
                            new TransactionTemplate(new DataSourceTransactionManager(source)));
            var monitoring = new MonitoringStore(jdbc);
            var schedule = config(UUID.randomUUID(), URL, 20, START);
            history.createSchedule(schedule, true, START);
            history.recordAdmissionFailure(schedule, START, "QUEUE_FULL", "Queue full.", false);
            history.recordAdmissionFailure(
                    schedule, START.plusSeconds(299), "QUEUE_FULL", "Queue full.", false);
            assertEquals(0L, monitoring.unreadCount());
            history.recordAdmissionFailure(
                    schedule, START.plusSeconds(300), "QUEUE_FULL", "Queue full.", false);
            history.recordAdmissionFailure(
                    schedule, START.plusSeconds(360), "QUEUE_FULL", "Queue full.", false);
            assertEquals(
                    1,
                    monitoring
                            .notifications(true, "ADMISSION_BLOCKED", null, schedule.id(), 20, 0)
                            .size());
            history.recordAdmissionFailure(
                    schedule,
                    START.plusSeconds(420),
                    "DESTINATION_PROHIBITED",
                    "Destination rejected.",
                    true);
            history.recordAdmissionFailure(
                    schedule,
                    START.plusSeconds(480),
                    "DESTINATION_PROHIBITED",
                    "Destination rejected.",
                    true);
            assertEquals(
                    1,
                    monitoring
                            .notifications(true, "DESTINATION_REJECTED", null, schedule.id(), 20, 0)
                            .size());

            var now = START.plusSeconds(540);
            var job =
                    new CrawlJob(
                            schedule.jobId(),
                            URL,
                            CrawlJob.State.QUEUED,
                            now,
                            null,
                            null,
                            null,
                            new Progress(0, 0, 0, 0),
                            20);
            assertTrue(history.enqueue(job, 20, 100, 1000, 250, schedule));
            var timedOut =
                    job.snapshot(
                            CrawlJob.State.TIMED_OUT,
                            now,
                            now.plusSeconds(1),
                            "Deadline exceeded.",
                            job.progress());
            assertTrue(history.terminal(timedOut));
            assertFalse(history.terminal(timedOut));
            assertEquals(
                    1,
                    monitoring
                            .notifications(true, "JOB_TIMED_OUT", null, schedule.id(), 20, 0)
                            .size());

            var next = history.schedule(schedule.id()).orElseThrow().config();
            var queued =
                    new CrawlJob(
                            next.jobId(),
                            URL,
                            CrawlJob.State.QUEUED,
                            next.dueAt(),
                            null,
                            null,
                            null,
                            new Progress(0, 0, 0, 0),
                            20);
            assertTrue(history.enqueue(queued, 20, 100, 1000, 250, next));
            assertTrue(
                    history.terminal(
                            queued.snapshot(
                                    CrawlJob.State.CANCELLED,
                                    null,
                                    next.dueAt(),
                                    "Cancelled.",
                                    queued.progress())));
            assertEquals(3, monitoring.markAllRead());
            assertEquals(0, monitoring.markAllRead());
            assertEquals(0L, new MonitoringStore(jdbc).unreadCount());
            history.configureMonitoring(
                    new com.crawlsight.persistence.MonitoringLimits(
                            1, 1, 65536, 1024, 1024, 1024, 2),
                    START.plusSeconds(172800));
            assertTrue(monitoring.notifications(null, null, null, null, 20, 0).isEmpty());

            var blocked = config(UUID.randomUUID(), URL, 20, START);
            history.createSchedule(blocked, true, START);
            history.recordAdmissionFailure(
                    blocked, START, "DESTINATION_PROHIBITED", "Rejected.", true);
            history.configureMonitoring(
                    new com.crawlsight.persistence.MonitoringLimits(
                            1, 1, 65536, 1024, 1024, 1024, 2),
                    START.plusSeconds(172800));
            history.recordAdmissionFailure(
                    blocked,
                    START.plusSeconds(172800),
                    "DESTINATION_PROHIBITED",
                    "Rejected.",
                    true);
            assertTrue(monitoring.notifications(null, null, null, null, 20, 0).isEmpty());
        }
    }

    private static CrawlSchedule config(UUID id, URI url, int pages, Instant due) {
        return new CrawlSchedule(
                id,
                url,
                new CrawlJobService.CrawlOptions(pages, 100),
                CrawlSchedule.Recurrence.CUSTOM,
                900,
                due);
    }

    private static UUID complete(
            CrawlHistory history, UUID scheduleId, Instant now, byte[] report) {
        var schedule = history.schedule(scheduleId).orElseThrow().config();
        var job =
                new CrawlJob(
                        schedule.jobId(),
                        schedule.destination(),
                        CrawlJob.State.QUEUED,
                        now,
                        null,
                        null,
                        null,
                        new Progress(0, 0, 0, 0),
                        schedule.options().maxPages());
        assertTrue(history.enqueue(job, schedule.options().maxPages(), 100, 1000, 250, schedule));
        assertTrue(
                history.update(
                        job.snapshot(CrawlJob.State.RUNNING, now, null, null, job.progress()),
                        CrawlJob.State.QUEUED));
        history.completeRunning(
                job.snapshot(
                        CrawlJob.State.COMPLETED, now, now.plusSeconds(1), null, job.progress()),
                1,
                report);
        return job.id();
    }

    private static void tick(AuditRegressionStore store, CrawlHistory history, Instant now)
            throws Exception {
        try (var worker =
                new AuditRegressionWorker(store, history, Clock.fixed(now, ZoneOffset.UTC))) {
            worker.tick();
        }
    }

    private static String state(JdbcTemplate jdbc, UUID id) {
        return jdbc
                .query(
                        "SELECT state FROM audit_regressions WHERE audit_id = ?",
                        (row, index) -> row.getString(1),
                        id)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private static byte[] report(boolean fetched, boolean missingTitle) {
        String finding =
                missingTitle
                        ? """
                        {"key":{"rule":"MISSING_PAGE_TITLE","source":"https://example.test/","target":"","qualifier":""},
                         "message":"Missing page title","severity":"MEDIUM"}
                        """
                        : "";
        String coverage =
                fetched
                        ? """
                        {"url":"https://example.test/","state":"FETCHED","statusCode":200,"html":{"title":"%s"}}
                        """
                                .formatted(missingTitle ? "" : "Healthy title")
                        : "";
        return """
        {"schemaVersion":1,"startUrl":"https://example.test/","findings":[%s],"coverage":{"urls":[%s]}}
        """
                .formatted(finding, coverage)
                .getBytes(StandardCharsets.UTF_8);
    }
}
