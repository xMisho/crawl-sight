package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.*;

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

class CrawlSchedulerTest {
    private static final Instant DUE = Instant.parse("2026-12-15T09:15:00Z");
    private static final URI PUBLIC = URI.create("https://example.test/");
    private static final CrawlJobService.CrawlOptions OPTIONS =
            new CrawlJobService.CrawlOptions(10, 500);

    @Test
    void fixedIntervalsCoalesceMissedRunsWithoutDrifting() {
        var daily =
                new CrawlSchedule(
                        UUID.randomUUID(),
                        PUBLIC,
                        OPTIONS,
                        CrawlSchedule.Recurrence.DAILY,
                        86400,
                        DUE);
        assertEquals(
                DUE.plus(Duration.ofDays(4)),
                daily.nextAfter(DUE.plus(Duration.ofDays(3)).plusSeconds(1)));
        var weekly =
                new CrawlSchedule(
                        UUID.randomUUID(),
                        PUBLIC,
                        OPTIONS,
                        CrawlSchedule.Recurrence.WEEKLY,
                        604800,
                        DUE);
        assertEquals(DUE.plus(Duration.ofDays(7)), weekly.nextAfter(DUE));
        assertThrows(IllegalArgumentException.class, () -> schedule(PUBLIC, 899));
        assertThrows(IllegalArgumentException.class, () -> schedule(PUBLIC, 2592001));
        assertThrows(
                IllegalArgumentException.class, () -> new CrawlJobService.CrawlOptions(1001, 500));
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
            var destinations =
                    new DestinationPolicy(
                            host -> {
                                try {
                                    bothResolving.await(2, TimeUnit.SECONDS);
                                } catch (InterruptedException exception) {
                                    Thread.currentThread().interrupt();
                                    throw new UnknownHostException(
                                            "Concurrent resolver was interrupted.");
                                } catch (java.util.concurrent.BrokenBarrierException
                                        | java.util.concurrent.TimeoutException exception) {
                                    throw new UnknownHostException(
                                            "Both schedulers must see the same due occurrence.");
                                }
                                return List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8}));
                            });
            try (var lease = db.history.acquireExecutionLease();
                    var jobs =
                            service(
                                    db.history,
                                    destinations,
                                    (destination, options, progress) -> {
                                        running.countDown();
                                        release.await(10, TimeUnit.SECONDS);
                                        return new byte[] {1};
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
                    assertEquals(
                            schedule.jobId(),
                            db.jdbc.queryForObject("SELECT id FROM crawl_jobs", UUID.class));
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
    void resumesCommittedQueuedJobAfterConnectionLossAndRejectsProhibitedDestination()
            throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var scope =
                    new com.crawlsight.crawler.CrawlScope(
                            null,
                            2,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            true,
                            2,
                            20,
                            new com.crawlsight.crawler.SitemapDiscovery.Options(
                                    true, List.of(PUBLIC.resolve("/manual.xml").toString())));
            var optionsBeforeRestart =
                    new CrawlJobService.CrawlOptions(
                            OPTIONS.maxPages(), OPTIONS.delayMillis(), scope);
            var schedule =
                    new CrawlSchedule(
                            UUID.randomUUID(),
                            PUBLIC,
                            optionsBeforeRestart,
                            CrawlSchedule.Recurrence.CUSTOM,
                            900,
                            DUE);
            db.history.createSchedule(schedule, true, DUE);
            var queued =
                    new CrawlJob(
                            schedule.jobId(),
                            PUBLIC,
                            CrawlJob.State.QUEUED,
                            DUE,
                            null,
                            null,
                            null,
                            new Progress(0, 0, 0, 0),
                            OPTIONS.maxPages());
            try (var previousLease = db.history.acquireExecutionLease()) {
                assertTrue(
                        db.history.enqueue(
                                queued,
                                OPTIONS.maxPages(),
                                OPTIONS.delayMillis(),
                                1000,
                                250,
                                schedule));
                int ownerPid;
                try (var statement = previousLease.createStatement();
                        var result = statement.executeQuery("SELECT pg_backend_pid()")) {
                    assertTrue(result.next());
                    ownerPid = result.getInt(1);
                }
                assertEquals(
                        Boolean.TRUE,
                        db.jdbc.queryForObject(
                                "SELECT pg_terminate_backend(?, 5000)", Boolean.class, ownerPid));
                assertFalse(previousLease.isValid(1));
            }
            assertEquals(DUE.plusSeconds(900), db.nextRun(schedule));
            var blocked = schedule(URI.create("http://service.internal/"), 900);
            db.history.createSchedule(blocked, true, DUE);
            var executed = new CountDownLatch(1);
            var restarted = new CrawlHistory(db.jdbc, db.transactions);
            try (var lease = restarted.acquireExecutionLease();
                    var jobs =
                            service(
                                    restarted,
                                    (destination, options, progress) -> {
                                        assertEquals(optionsBeforeRestart, options);
                                        executed.countDown();
                                        return new byte[] {1};
                                    });
                    var scheduler = scheduler(restarted, jobs, DUE.plusSeconds(1))) {
                scheduler.tick();
                assertTrue(executed.await(5, TimeUnit.SECONDS));
                assertEquals(1, db.countJobs());
                assertEquals(DUE, db.nextRun(blocked));
                assertNotNull(
                        db.jdbc.queryForObject(
                                "SELECT last_error FROM crawl_schedules WHERE id = ?",
                                String.class,
                                blocked.id()));
                assertEquals(
                        schedule.jobId(),
                        db.jdbc.queryForObject("SELECT id FROM crawl_jobs", UUID.class));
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
            try (var jobs =
                            service(
                                    db.history,
                                    (destination, options, progress) -> {
                                        running.countDown();
                                        release.await(10, TimeUnit.SECONDS);
                                        return new byte[] {1};
                                    });
                    var scheduler = scheduler(db.history, jobs, DUE)) {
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
            var capped =
                    new CrawlHistory(
                            db.jdbc,
                            db.transactions,
                            new CrawlHistory.StorageLimits(Duration.ofDays(30), 4, 10, 1024));
            try (var jobs =
                            service(
                                    capped,
                                    (destination, options, progress) ->
                                            fail("Quota should prevent dispatch."));
                    var scheduler = scheduler(capped, jobs, DUE)) {
                scheduler.tick();
                assertEquals(4, db.countJobs());
                assertEquals(DUE, db.nextRun(schedule));
                assertNull(
                        db.jdbc.queryForObject(
                                "SELECT last_job_id FROM crawl_schedules WHERE id = ?",
                                UUID.class,
                                schedule.id()));
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void managesSchedulesOverHttpAndPreservesAnAdmittedJob() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var running = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            try (var jobs =
                            service(
                                    db.history,
                                    (destination, options, progress) -> {
                                        running.countDown();
                                        release.await(10, TimeUnit.SECONDS);
                                        return new byte[] {1};
                                    });
                    var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                var controller = new CrawlScheduleController(db.history, jobs, 1);
                var api =
                        org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                                        controller)
                                .addFilters(new com.crawlsight.api.ApiRequestFilter())
                                .build();
                String config =
                        """
                        {"url":"https://example.test/","recurrence":"DAILY","nextRunAt":"2026-12-15T09:15:00Z","scope":{"removeTrackingParameters":true,"maxDepth":2},"enabled":false}
                        """;
                String collection = "/api/v1/schedules";
                assertEquals(
                        403,
                        exchange(
                                        api,
                                        "POST",
                                        collection,
                                        config.replace("example.test", "service.internal"))
                                .getStatus());
                var created = exchange(api, "POST", collection, config);
                assertEquals(201, created.getStatus(), created.getContentAsString());
                String path = created.getHeader("Location");
                assertNotNull(path);
                UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
                assertEquals(507, exchange(api, "POST", collection, config).getStatus());
                assertEquals(
                        200, exchange(api, "GET", collection + "?page=1&size=1", null).getStatus());
                assertEquals(400, exchange(api, "GET", collection + "?size=51", null).getStatus());
                assertEquals(200, exchange(api, "GET", path, null).getStatus());
                assertEquals(
                        400,
                        exchange(
                                        api,
                                        "PUT",
                                        path,
                                        "{\"url\":\"https://example.test/\",\"recurrence\":\"WEEKLY\"}")
                                .getStatus());
                assertEquals(
                        200,
                        exchange(api, "PUT", path, config.replace(",\"enabled\":false", ""))
                                .getStatus());
                var schedule = db.history.schedule(id).orElseThrow().config();
                assertEquals(
                        2,
                        new CrawlHistory(db.jdbc, db.transactions)
                                .schedule(id)
                                .orElseThrow()
                                .config()
                                .options()
                                .scope()
                                .maxDepth());
                var first = threads.submit(() -> exchange(api, "POST", path + "/run", null));
                var second = threads.submit(() -> exchange(api, "POST", path + "/run", null));
                var responses =
                        List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
                assertEquals(
                        List.of(202, 409),
                        responses.stream().map(response -> response.getStatus()).sorted().toList());
                assertTrue(running.await(5, TimeUnit.SECONDS));
                assertEquals(DUE, db.nextRun(schedule));
                assertEquals(200, exchange(api, "POST", path + "/resume", null).getStatus());
                try (var scheduler = scheduler(db.history, jobs, DUE.plusSeconds(1))) {
                    scheduler.tick();
                }
                assertEquals(1, db.countJobs());
                assertEquals(200, exchange(api, "POST", path + "/pause", null).getStatus());
                assertEquals(200, exchange(api, "GET", path + "/jobs", null).getStatus());
                UUID jobId = db.history.schedule(id).orElseThrow().lastJobId();
                assertEquals(204, exchange(api, "DELETE", path, null).getStatus());
                assertEquals(404, exchange(api, "GET", path + "/jobs", null).getStatus());
                assertEquals(CrawlJob.State.RUNNING, db.history.find(jobId).orElseThrow().state());
                release.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (db.history.report(jobId).isEmpty() && System.nanoTime() < deadline)
                    Thread.sleep(10);
                assertArrayEquals(new byte[] {1}, db.history.report(jobId).orElseThrow());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void pauseAndDeletePreventAutomaticAdmissionDuringDestinationValidation() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                for (boolean delete : List.of(false, true)) {
                    var schedule = schedule(PUBLIC, 900);
                    db.history.createSchedule(schedule, true, DUE);
                    var entered = new CountDownLatch(1);
                    var release = new CountDownLatch(1);
                    var destinations =
                            new DestinationPolicy(
                                    host -> {
                                        entered.countDown();
                                        try {
                                            if (!release.await(2, TimeUnit.SECONDS))
                                                throw new UnknownHostException(
                                                        "Mutation did not finish.");
                                        } catch (InterruptedException exception) {
                                            Thread.currentThread().interrupt();
                                            throw new UnknownHostException(
                                                    "Destination lookup interrupted.");
                                        }
                                        return List.of(
                                                InetAddress.getByAddress(new byte[] {8, 8, 8, 8}));
                                    });
                    try (var jobs =
                                    service(
                                            db.history,
                                            destinations,
                                            (destination, options, progress) ->
                                                    fail("Unexpected dispatch."));
                            var scheduler = scheduler(db.history, jobs, DUE)) {
                        var controller = new CrawlScheduleController(db.history, jobs, 100);
                        var admission = threads.submit(scheduler::tick);
                        try {
                            assertTrue(entered.await(2, TimeUnit.SECONDS));
                            if (delete) {
                                assertEquals(
                                        204,
                                        controller.delete(schedule.id()).getStatusCode().value());
                            } else {
                                assertFalse(controller.pause(schedule.id()).enabled());
                            }
                        } finally {
                            release.countDown();
                        }
                        admission.get(5, TimeUnit.SECONDS);
                        assertEquals(0, db.countJobs());
                        if (!delete) assertEquals(DUE, db.nextRun(schedule));
                    }
                }
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void protectsOriginAdmissionAndReconcilesAnOldOccurrenceAfterJobDeletion() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var schedule = schedule(PUBLIC, 900);
            db.history.createSchedule(schedule, true, DUE);
            var first =
                    new CrawlJob(
                            schedule.jobId(),
                            PUBLIC,
                            CrawlJob.State.QUEUED,
                            DUE,
                            null,
                            null,
                            null,
                            new Progress(0, 0, 0, 0),
                            OPTIONS.maxPages());
            assertTrue(db.history.enqueue(first, 10, 500, 1000, 250, schedule, false, true));
            var competing =
                    new CrawlJob(
                            UUID.randomUUID(),
                            PUBLIC.resolve("/second"),
                            CrawlJob.State.QUEUED,
                            DUE,
                            null,
                            null,
                            null,
                            first.progress(),
                            OPTIONS.maxPages());
            assertThrows(
                    CrawlHistory.OriginBusy.class,
                    () -> db.history.enqueue(competing, 10, 500, 1000, 250, null, false, true));
            try (var jobs =
                    service(
                            db.history,
                            (destination, options, progress) ->
                                    fail("Cancelled recovery job ran."))) {
                assertEquals(
                        CrawlJob.State.CANCELLED, jobs.cancel(first.id()).orElseThrow().state());
                assertTrue(db.history.queuedScheduleJobs(DUE, 8).isEmpty());
            }
            db.jdbc.update("DELETE FROM crawl_jobs WHERE id = ?", first.id());
            db.history.editSchedule(schedule, DUE).orElseThrow();
            assertFalse(db.history.enqueue(first, 10, 500, 1000, 250, schedule, false, true));
            assertEquals(DUE.plusSeconds(900), db.nextRun(schedule));
            assertEquals(0, db.countJobs());
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void recoveredValidationFailuresBackOffWithoutBlockingAnotherJob() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            for (var url :
                    List.of(
                            "https://fail-one.example/",
                            "https://fail-two.example/",
                            PUBLIC.toString())) {
                var schedule = schedule(URI.create(url), 900);
                db.history.createSchedule(schedule, true, DUE);
                var job =
                        new CrawlJob(
                                schedule.jobId(),
                                schedule.destination(),
                                CrawlJob.State.QUEUED,
                                DUE,
                                null,
                                null,
                                null,
                                new Progress(0, 0, 0, 0),
                                OPTIONS.maxPages());
                assertTrue(db.history.enqueue(job, 10, 500, 1000, 250, schedule));
            }
            var executed = new CountDownLatch(1);
            var destinations =
                    new DestinationPolicy(
                            host -> {
                                if (host.startsWith("fail-"))
                                    throw new IllegalStateException("Resolver unavailable");
                                return List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8}));
                            });
            try (var jobs =
                    service(
                            db.history,
                            destinations,
                            (destination, options, progress) -> {
                                executed.countDown();
                                return new byte[] {1};
                            })) {
                for (long seconds : new long[] {1, 16, 46, 106, 226}) {
                    try (var sweep = scheduler(db.history, jobs, DUE.plusSeconds(seconds))) {
                        sweep.tick();
                    }
                }
                assertTrue(executed.await(5, TimeUnit.SECONDS));
                assertEquals(
                        2L,
                        db.jdbc.queryForObject(
                                """
                                SELECT count(*) FROM crawl_jobs WHERE state = 'FAILED' AND recovery_attempts = 4
                                """,
                                Long.class));
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "crawlsight.test.postgres", matches = "true")
    void originRemainsBusyWhileCancelledWorkerUnwinds() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var db = new Database(postgres);
            var started = new CountDownLatch(1);
            var interrupted = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var destinations =
                    new DestinationPolicy(
                            host -> List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8})));
            try (var jobs =
                    new CrawlJobService(
                            destinations,
                            (destination, options, progress) -> {
                                started.countDown();
                                try {
                                    release.await();
                                } catch (InterruptedException exception) {
                                    interrupted.countDown();
                                    release.await();
                                    throw exception;
                                }
                                return new byte[] {1};
                            },
                            new CrawlJobService.Limits(
                                    2, 3, Duration.ofMinutes(1), 10, Duration.ofMinutes(1)),
                            1024,
                            db.history,
                            null,
                            true)) {
                try {
                    var running = jobs.submit(PUBLIC);
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    assertEquals(
                            CrawlJob.State.CANCELLED,
                            jobs.cancel(running.id()).orElseThrow().state());
                    assertTrue(interrupted.await(5, TimeUnit.SECONDS));
                    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                        var attempts =
                                List.of(
                                        pool.submit(
                                                () ->
                                                        assertThrows(
                                                                CrawlHistory.OriginBusy.class,
                                                                () ->
                                                                        jobs.submit(
                                                                                PUBLIC.resolve(
                                                                                        "/second")))),
                                        pool.submit(
                                                () ->
                                                        assertThrows(
                                                                CrawlHistory.OriginBusy.class,
                                                                () ->
                                                                        jobs.submit(
                                                                                PUBLIC.resolve(
                                                                                        "/third")))));
                        for (var attempt : attempts) attempt.get(5, TimeUnit.SECONDS);
                    }
                    assertEquals(1, db.countJobs());
                } finally {
                    release.countDown();
                }
            }
        }
    }

    private static org.springframework.mock.web.MockHttpServletResponse exchange(
            org.springframework.test.web.servlet.MockMvc api,
            String method,
            String path,
            String body)
            throws Exception {
        var request =
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                                org.springframework.http.HttpMethod.valueOf(method), path)
                        .header("Host", "127.0.0.1:8766")
                        .with(
                                mock -> {
                                    mock.setLocalPort(8766);
                                    return mock;
                                });
        if (body != null) request.contentType("application/json").content(body);
        return api.perform(request).andReturn().getResponse();
    }

    private static CrawlSchedule schedule(URI destination, int seconds) {
        return new CrawlSchedule(
                UUID.randomUUID(),
                destination,
                OPTIONS,
                CrawlSchedule.Recurrence.CUSTOM,
                seconds,
                DUE);
    }

    private static CrawlScheduler scheduler(
            CrawlHistory history, CrawlJobService jobs, Instant now) {
        return new CrawlScheduler(history, jobs, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static CrawlJobService service(CrawlHistory history, CrawlJobService.ReportWork work) {
        return service(
                history,
                new DestinationPolicy(
                        host -> List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8}))),
                work);
    }

    private static CrawlJobService service(
            CrawlHistory history, DestinationPolicy destinations, CrawlJobService.ReportWork work) {
        return new CrawlJobService(
                destinations,
                work,
                new CrawlJobService.Limits(1, 3, Duration.ofMinutes(1), 10, Duration.ofMinutes(1)),
                1024,
                history);
    }

    private static final class Database {
        final JdbcTemplate jdbc;
        final TransactionTemplate transactions;
        final CrawlHistory history;

        Database(PostgreSQLContainer postgres) {
            var data =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(data).load().migrate();
            jdbc = new JdbcTemplate(data);
            transactions = new TransactionTemplate(new DataSourceTransactionManager(data));
            history = new CrawlHistory(jdbc, transactions);
        }

        Instant nextRun(CrawlSchedule schedule) {
            return jdbc.queryForObject(
                            "SELECT next_run_at FROM crawl_schedules WHERE id = ?",
                            Timestamp.class,
                            schedule.id())
                    .toInstant();
        }

        int countJobs() {
            return jdbc.queryForObject("SELECT count(*) FROM crawl_jobs", Integer.class);
        }
    }
}
