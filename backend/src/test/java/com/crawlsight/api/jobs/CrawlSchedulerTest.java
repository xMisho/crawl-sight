package com.crawlsight.api.jobs;

import com.crawlsight.crawler.SiteCrawler.Progress;
import com.crawlsight.persistence.CrawlHistory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CrawlSchedulerTest {
    private static final Instant DUE = Instant.parse("2026-12-15T09:15:00Z");
    private static final URI PUBLIC = URI.create("https://example.test/");
    private static final CrawlJobService.CrawlOptions OPTIONS = new CrawlJobService.CrawlOptions(10, 500);

    @Test
    void fixedIntervalsCoalesceMissedRunsWithoutDrifting() {
        var daily = new CrawlSchedule(UUID.randomUUID(), PUBLIC, OPTIONS, CrawlSchedule.Recurrence.DAILY, 86400, DUE);
        assertEquals(DUE.plus(Duration.ofDays(4)), daily.nextAfter(DUE.plus(Duration.ofDays(3)).plusSeconds(1)));
        var weekly = new CrawlSchedule(UUID.randomUUID(), PUBLIC, OPTIONS, CrawlSchedule.Recurrence.WEEKLY, 604800, DUE);
        assertEquals(DUE.plus(Duration.ofDays(7)), weekly.nextAfter(DUE));
        assertThrows(IllegalArgumentException.class, () -> schedule(PUBLIC, 899));
        assertThrows(IllegalArgumentException.class, () -> schedule(PUBLIC, 2592001));
        assertThrows(IllegalArgumentException.class, () -> new CrawlJobService.CrawlOptions(51, 500));
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void concurrentTicksClaimOnceAndSkipAnOverlappingExecution() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var schedule = schedule(PUBLIC, 900);
            db.history.createSchedule(schedule, true, DUE.minusSeconds(1));
            db.history.createSchedule(schedule(PUBLIC, 900), false, DUE.minusSeconds(1));
            var running = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var bothResolving = new CyclicBarrier(2);
            var destinations = new DestinationPolicy(host -> {
                try {
                    bothResolving.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new UnknownHostException("Concurrent resolver was interrupted.");
                } catch (java.util.concurrent.BrokenBarrierException | java.util.concurrent.TimeoutException exception) {
                    throw new UnknownHostException("Both schedulers must see the same due occurrence.");
                }
                return List.of(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}));
            });
            try (var lease = db.history.acquireExecutionLease();
                 var jobs = service(db.history, destinations, (destination, options, progress) -> {
                     running.countDown();
                     release.await(10, TimeUnit.SECONDS);
                     return new byte[]{1};
                 });
                 var first = scheduler(db.history, jobs, DUE);
                 var second = scheduler(db.history, jobs, DUE);
                 var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                try {
                    var a = threads.submit(first::tick);
                    var b = threads.submit(second::tick);
                    a.get(10, TimeUnit.SECONDS);
                    b.get(10, TimeUnit.SECONDS);
                    assertTrue(running.await(5, TimeUnit.SECONDS));
                    assertEquals(1, db.countJobs());
                    assertEquals(DUE.plusSeconds(900), db.nextRun(schedule));
                    assertEquals(schedule.jobId(), db.jdbc.queryForObject("SELECT id FROM crawl_jobs", UUID.class));
                    try (var later = scheduler(db.history, jobs, DUE.plusSeconds(901))) {
                        later.tick();
                    }
                    assertEquals(1, db.countJobs());
                    assertEquals(DUE.plusSeconds(900), db.nextRun(schedule));
                } finally {
                    release.countDown();
                }
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void resumesCommittedQueuedJobAfterRestartAndRejectsProhibitedDestination() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var schedule = schedule(PUBLIC, 900);
            db.history.createSchedule(schedule, true, DUE);
            var queued = new CrawlJob(schedule.jobId(), PUBLIC, CrawlJob.State.QUEUED, DUE, null, null, null,
                    new Progress(0, 0, 0, 0), OPTIONS.maxPages());
            var previousLease = db.history.acquireExecutionLease();
            try {
                assertTrue(db.history.enqueue(queued, OPTIONS.maxPages(), OPTIONS.delayMillis(), 1000, 250, schedule));
            } finally {
                CrawlHistory.releaseExecutionLease(previousLease);
            }
            assertEquals(DUE.plusSeconds(900), db.nextRun(schedule));
            var blocked = schedule(URI.create("http://service.internal/"), 900);
            db.history.createSchedule(blocked, true, DUE);
            var executed = new CountDownLatch(1);
            var restarted = new CrawlHistory(db.jdbc, db.transactions);
            try (var lease = restarted.acquireExecutionLease();
                 var jobs = service(restarted, (destination, options, progress) -> {
                     assertEquals(OPTIONS, options);
                     executed.countDown();
                     return new byte[]{1};
                 });
                 var scheduler = scheduler(restarted, jobs, DUE.plusSeconds(1))) {
                scheduler.tick();
                assertTrue(executed.await(5, TimeUnit.SECONDS));
                assertEquals(1, db.countJobs());
                assertEquals(DUE, db.nextRun(blocked));
                assertNotNull(db.jdbc.queryForObject("SELECT last_error FROM crawl_schedules WHERE id = ?",
                        String.class, blocked.id()));
                assertEquals(schedule.jobId(), db.jdbc.queryForObject("SELECT id FROM crawl_jobs", UUID.class));
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void capacityExhaustionLeavesTheOccurrenceDue() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var schedule = schedule(PUBLIC, 900);
            db.history.createSchedule(schedule, true, DUE);
            var running = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            try (var jobs = service(db.history, (destination, options, progress) -> {
                running.countDown();
                release.await(10, TimeUnit.SECONDS);
                return new byte[]{1};
            }); var scheduler = scheduler(db.history, jobs, DUE)) {
                try {
                    jobs.submit(PUBLIC);
                    assertTrue(running.await(5, TimeUnit.SECONDS));
                    for (int count = 0; count < 3; count++) jobs.submit(PUBLIC);
                    scheduler.tick();
                    assertEquals(4, db.countJobs());
                    assertEquals(DUE, db.nextRun(schedule));
                } finally {
                    release.countDown();
                }
            }
            var capped = new CrawlHistory(db.jdbc, db.transactions,
                    new CrawlHistory.StorageLimits(Duration.ofDays(30), 4, 10, 1024));
            try (var jobs = service(capped, (destination, options, progress) -> fail("Quota should prevent dispatch."));
                 var scheduler = scheduler(capped, jobs, DUE)) {
                scheduler.tick();
                assertEquals(4, db.countJobs());
                assertEquals(DUE, db.nextRun(schedule));
                assertNull(db.jdbc.queryForObject("SELECT last_job_id FROM crawl_schedules WHERE id = ?",
                        UUID.class, schedule.id()));
            }
        }
    }

    private static CrawlSchedule schedule(URI destination, int seconds) {
        return new CrawlSchedule(UUID.randomUUID(), destination, OPTIONS, CrawlSchedule.Recurrence.CUSTOM, seconds, DUE);
    }

    private static CrawlScheduler scheduler(CrawlHistory history, CrawlJobService jobs, Instant now) {
        return new CrawlScheduler(history, jobs, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static CrawlJobService service(CrawlHistory history, CrawlJobService.ReportWork work) {
        return service(history, new DestinationPolicy(host -> List.of(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}))), work);
    }

    private static CrawlJobService service(CrawlHistory history, DestinationPolicy destinations, CrawlJobService.ReportWork work) {
        return new CrawlJobService(destinations, work,
                new CrawlJobService.Limits(1, 3, Duration.ofMinutes(1), 10, Duration.ofMinutes(1)), 1024, history);
    }

    private static final class Database {
        final JdbcTemplate jdbc;
        final TransactionTemplate transactions;
        final CrawlHistory history;

        Database(PostgreSQLContainer postgres) {
            var data = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(data).load().migrate();
            jdbc = new JdbcTemplate(data);
            transactions = new TransactionTemplate(new DataSourceTransactionManager(data));
            history = new CrawlHistory(jdbc, transactions);
        }

        Instant nextRun(CrawlSchedule schedule) {
            return jdbc.queryForObject("SELECT next_run_at FROM crawl_schedules WHERE id = ?", Timestamp.class, schedule.id()).toInstant();
        }

        int countJobs() {
            return jdbc.queryForObject("SELECT count(*) FROM crawl_jobs", Integer.class);
        }
    }
}
