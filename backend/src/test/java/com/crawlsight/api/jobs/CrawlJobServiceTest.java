package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.*;

import static java.util.concurrent.TimeUnit.SECONDS;

import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.persistence.CrawlHistory;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class CrawlJobServiceTest {
    private static final URI URL = URI.create("https://example.com/");
    private static final Duration RETENTION = Duration.ofMinutes(1);

    @Test
    void boundsQueueAndWorkersAndCancelsQueuedAndRunningWork() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var runs = new AtomicInteger();
        try (var service =
                new CrawlJobService(
                        publicFixture(),
                        destination -> {
                            if (runs.incrementAndGet() == 1) {
                                entered.countDown();
                                try {
                                    release.await();
                                } catch (InterruptedException exception) {
                                    interrupted.countDown();
                                    throw exception;
                                }
                            }
                        },
                        limits(Duration.ofSeconds(10), 10, RETENTION))) {
            var first = service.submit(URL);
            assertTrue(entered.await(3, SECONDS));
            assertEquals(State.RUNNING, service.find(first.id()).orElseThrow().state());

            var queued = service.submit(URL);
            assertEquals(State.QUEUED, service.find(queued.id()).orElseThrow().state());
            assertThrows(CrawlJobService.QueueFullException.class, () -> service.submit(URL));
            assertEquals(2, service.list().size());
            assertEquals(State.CANCELLED, service.cancel(queued.id()).orElseThrow().state());

            var next = service.submit(URL);
            assertEquals(State.CANCELLED, service.cancel(first.id()).orElseThrow().state());
            assertTrue(interrupted.await(3, SECONDS));
            awaitState(service, next.id(), State.COMPLETED);
            assertEquals(State.COMPLETED, service.cancel(next.id()).orElseThrow().state());
            assertEquals(State.CANCELLED, service.find(first.id()).orElseThrow().state());
            assertEquals(2, runs.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void racingCancellationAndCompletionLeaveOneTerminalState() throws Exception {
        var running = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var observed = new AtomicReference<CrawlJob>();
        try (var service =
                new CrawlJobService(
                        publicFixture(),
                        destination -> {
                            running.countDown();
                            finish.await();
                        },
                        limits(Duration.ofSeconds(5), 10, RETENTION))) {
            var job = service.submit(URL);
            assertTrue(running.await(3, SECONDS));
            var cancel =
                    Thread.ofPlatform()
                            .start(
                                    () -> {
                                        finish.countDown();
                                        observed.set(service.cancel(job.id()).orElseThrow());
                                    });
            cancel.join(Duration.ofSeconds(3));
            assertFalse(cancel.isAlive());
            var terminal = observed.get();
            assertTrue(terminal.state() == State.CANCELLED || terminal.state() == State.COMPLETED);
            service.close();
            assertEquals(terminal, service.find(job.id()).orElseThrow());
        }
    }

    @Test
    void timesOutRunningWorkAndEvictsTerminalJobsByCountAndAge() throws Exception {
        var timedOut = new CountDownLatch(1);
        var runs = new AtomicInteger();
        try (var service =
                new CrawlJobService(
                        publicFixture(),
                        destination -> {
                            if (runs.incrementAndGet() == 1) {
                                try {
                                    Thread.sleep(Duration.ofMinutes(1));
                                } catch (InterruptedException exception) {
                                    timedOut.countDown();
                                    throw exception;
                                }
                            }
                        },
                        limits(Duration.ofMillis(300), 1, Duration.ofSeconds(1)))) {
            var first = service.submit(URL);
            assertTrue(timedOut.await(3, SECONDS));
            assertEquals(
                    "Execution deadline exceeded.",
                    awaitState(service, first.id(), State.TIMED_OUT).reason());

            var second = service.submit(URL);
            awaitState(service, second.id(), State.COMPLETED);
            assertTrue(service.find(first.id()).isEmpty());
            long waitUntil = System.nanoTime() + SECONDS.toNanos(4);
            while (service.find(second.id()).isPresent() && System.nanoTime() < waitUntil)
                Thread.sleep(10);
            assertTrue(service.find(second.id()).isEmpty());
        }
    }

    @Test
    void disallowsUnapprovedDestinationsBeforeCreatingJobsAndClosesGracefully() throws Exception {
        var runs = new AtomicInteger();
        var publicAddress = InetAddress.getByName("8.8.8.8");
        var localAddress = InetAddress.getByName("127.0.0.1");
        var policy = new DestinationPolicy(host -> List.of(publicAddress, localAddress));
        try (var service =
                new CrawlJobService(
                        policy,
                        destination -> runs.incrementAndGet(),
                        limits(Duration.ofSeconds(10), 10, RETENTION))) {
            assertThrows(
                    DestinationPolicy.ProhibitedDestinationException.class,
                    () -> service.submit(URL));
            assertTrue(service.list().isEmpty());
            assertEquals(0, runs.get());
        }

        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        try (var service =
                new CrawlJobService(
                        publicFixture(),
                        destination -> {
                            started.countDown();
                            try {
                                Thread.sleep(Duration.ofMinutes(1));
                            } catch (InterruptedException exception) {
                                interrupted.countDown();
                                throw exception;
                            }
                        },
                        limits(Duration.ofSeconds(10), 10, RETENTION))) {
            var running = service.submit(URL);
            assertTrue(started.await(3, SECONDS));
            var queued = service.submit(URL);
            service.close();
            assertTrue(interrupted.await(3, SECONDS));
            assertEquals(State.CANCELLED, service.find(running.id()).orElseThrow().state());
            assertEquals(State.CANCELLED, service.find(queued.id()).orElseThrow().state());
            assertThrows(IllegalStateException.class, () -> service.submit(URL));
        }
    }

    @Test
    void evictsOldReportsByBytesAndFailsOversizedOutput() throws Exception {
        var executions = new AtomicInteger();
        try (var service =
                new CrawlJobService(
                        publicFixture(),
                        (destination, options, progress) ->
                                new byte[executions.incrementAndGet() == 3 ? 11 : 6],
                        limits(Duration.ofSeconds(5), 10, RETENTION),
                        10)) {
            var first = service.submit(URL);
            awaitState(service, first.id(), State.COMPLETED);
            assertEquals(6, service.report(first.id()).length);
            var second = service.submit(URL);
            awaitState(service, second.id(), State.COMPLETED);
            assertTrue(service.find(first.id()).isEmpty());
            assertEquals(6, service.report(second.id()).length);
            var third = service.submit(URL);
            assertEquals(
                    "Audit report exceeds the size limit.",
                    awaitState(service, third.id(), State.FAILED).reason());
            assertThrows(CrawlJobService.ReportUnavailable.class, () -> service.report(third.id()));
        }
    }

    @Test
    void completionClaimKeepsOtherJobsResponsiveAndWinsLateCancellation() throws Exception {
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var transactionCount = new AtomicInteger();
        var blockedTransaction =
                new TransactionTemplate() {
                    @Override
                    public <T> T execute(TransactionCallback<T> action) {
                        if (transactionCount.incrementAndGet() != 2) return null;
                        writing.countDown();
                        try {
                            if (!release.await(10, SECONDS))
                                throw new AssertionError("Write was never released");
                            return null;
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(exception);
                        }
                    }
                };
        var progressWrites = new AtomicInteger();
        var jdbc =
                new JdbcTemplate() {
                    @Override
                    @SuppressWarnings("unchecked")
                    public <T> List<T> query(
                            String sql,
                            org.springframework.jdbc.core.RowMapper<T> mapper,
                            Object... args) {
                        var now = java.time.Instant.now();
                        return List.of(
                                (T)
                                        new CrawlJob(
                                                (UUID) args[0],
                                                URL,
                                                State.COMPLETED,
                                                now,
                                                now,
                                                now,
                                                null,
                                                new com.crawlsight.crawler.SiteCrawler.Progress(
                                                        2, 2, 0, 0)));
                    }

                    @Override
                    public int update(String sql, Object... args) {
                        if (sql.stripLeading()
                                .startsWith("UPDATE crawl_jobs SET attempted_pages")) {
                            progressWrites.incrementAndGet();
                        }
                        return 1;
                    }
                };
        var history = new CrawlHistory(jdbc, blockedTransaction);
        try (var service =
                        new CrawlJobService(
                                publicFixture(),
                                (destination, options, progress) -> {
                                    progress.accept(
                                            new com.crawlsight.crawler.SiteCrawler.Progress(
                                                    1, 2, 1, 0));
                                    progress.accept(
                                            new com.crawlsight.crawler.SiteCrawler.Progress(
                                                    2, 2, 0, 0));
                                    return new byte[] {1};
                                },
                                limits(Duration.ofSeconds(10), 10, RETENTION),
                                10,
                                history);
                var caller = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var first = service.submit(URL);
            try {
                assertTrue(writing.await(4, SECONDS));
                assertEquals(1, progressWrites.get());
                assertEquals(2, service.find(first.id()).orElseThrow().progress().attemptedPages());
                caller.submit(
                                () -> {
                                    assertEquals(
                                            State.RUNNING,
                                            service.cancel(first.id()).orElseThrow().state());
                                    var second = service.submit(URL);
                                    assertEquals(
                                            State.CANCELLED,
                                            service.cancel(second.id()).orElseThrow().state());
                                })
                        .get(3, SECONDS);
            } finally {
                release.countDown();
            }
            awaitState(service, first.id(), State.COMPLETED);
        }
    }

    private static CrawlJob awaitState(CrawlJobService service, UUID id, State expected)
            throws Exception {
        long deadline = System.nanoTime() + SECONDS.toNanos(4);
        do {
            var job = service.find(id).orElseThrow();
            if (job.state() == expected) return job;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        var job = service.find(id).orElseThrow();
        assertEquals(expected, job.state());
        return job;
    }

    private static DestinationPolicy publicFixture() throws Exception {
        var address = InetAddress.getByName("8.8.8.8");
        return new DestinationPolicy(host -> List.of(address));
    }

    private static CrawlJobService.Limits limits(
            Duration timeout, int retained, Duration retention) {
        return new CrawlJobService.Limits(1, 1, timeout, retained, retention);
    }
}
