package com.crawlsight.api.jobs;

import com.crawlsight.export.AuditJson;
import com.crawlsight.persistence.CrawlHistory;

import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.api.jobs.DestinationPolicy.ApprovedDestination;
import com.crawlsight.crawler.SiteCrawler.Progress;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class CrawlJobService implements AutoCloseable {
    private final Object lock = new Object();
    private final Map<UUID, Entry> jobs = new LinkedHashMap<>();
    static final int MAX_REPORT_BYTES = 8 * 1024 * 1024;
    static final int RETAINED_REPORT_BYTES = 24 * 1024 * 1024;
    private static final Progress EMPTY_PROGRESS = new Progress(0, 0, 0, 0);

    private final DestinationAdmission destinations;
    private final ReportWork work;
    private final CrawlHistory history;
    private final int retainedReportBytes;
    private long reportBytes;
    private final Limits limits;
    private final ThreadPoolExecutor workers;
    private final ScheduledThreadPoolExecutor timers;
    private boolean closed;

    public CrawlJobService(DestinationPolicy destinations, Work work, Limits limits) {
        this(destinations, (destination, options, progress) -> {
            work.run(destination);
            return null;
        }, limits, RETAINED_REPORT_BYTES);
    }

    CrawlJobService(DestinationPolicy destinations, ReportWork work, Limits limits, int retainedReportBytes) {
        this(destinations, work, limits, retainedReportBytes, null);
    }

    CrawlJobService(DestinationPolicy destinations, ReportWork work, Limits limits, int retainedReportBytes,
                    CrawlHistory history) {
        this.history = history;
        this.work = Objects.requireNonNull(work);
        this.limits = Objects.requireNonNull(limits);
        if (retainedReportBytes < 1) throw new IllegalArgumentException("Report retention must be positive.");
        this.retainedReportBytes = retainedReportBytes;
        this.destinations = new DestinationAdmission(Objects.requireNonNull(destinations),
                2, 4, Duration.ofSeconds(3));
        workers = new ThreadPoolExecutor(limits.workers(), limits.workers(), 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(limits.queueCapacity()),
                Thread.ofPlatform().name("crawlsight-job-", 0).factory());
        timers = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("crawlsight-job-timer").factory());
        timers.setRemoveOnCancelPolicy(true);
        long sweepMillis = Math.min(limits.retention().toMillis(), 1000);
        timers.scheduleWithFixedDelay(this::expireRetainedJobs, sweepMillis, sweepMillis, TimeUnit.MILLISECONDS);
    }

    public CrawlJob submit(URI url) {
        return submit(url, new CrawlOptions(20, 1000));
    }

    CrawlJob submit(URI url, CrawlOptions options) {
        synchronized (lock) {
            requireOpen();
        }
        ApprovedDestination destination = destinations.approve(url);
        synchronized (lock) {
            requireOpen();
            var job = new CrawlJob(UUID.randomUUID(), destination.url(), State.QUEUED, Instant.now(), null, null, null, EMPTY_PROGRESS);
            var entry = new Entry(job, destination, options);
            jobs.put(job.id(), entry);
            try {
                workers.execute(entry);
            } catch (RejectedExecutionException exception) {
                jobs.remove(job.id());
                throw new QueueFullException();
            }
            return job;
        }
    }

    public Optional<CrawlJob> find(UUID id) {
        synchronized (lock) {
            Entry entry = jobs.get(id);
            if (entry != null) return Optional.of(entry.job);
        }
        return history == null ? Optional.empty() : history.find(id);
    }

    public List<CrawlJob> list() {
        synchronized (lock) {
            return jobs.values().stream().map(entry -> entry.job).toList();
        }
    }

    public Optional<CrawlJob> cancel(UUID id) {
        synchronized (lock) {
            Entry entry = jobs.get(id);
            if (entry == null) return Optional.empty();
            if (!entry.job.state().terminal()) stop(entry, State.CANCELLED, "Cancellation requested.");
            return Optional.of(entry.job);
        }
    }

    byte[] report(UUID id) {
        synchronized (lock) {
            var entry = jobs.get(id);
            if (entry != null) {
                if (entry.report != null) return entry.report;
                if (entry.job.state() != State.COMPLETED || history == null) throw new ReportUnavailable();
            }
        }
        if (history == null) throw new UnknownJob();
        return history.report(id).orElseThrow(UnknownJob::new);
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("The job service is shutting down.");
    }

    private void stop(Entry entry, State state, String reason) {
        if (entry.job.state() == State.QUEUED) workers.remove(entry);
        finish(entry, state, reason);
        if (entry.runner != null) entry.runner.interrupt();
    }

    private void finish(Entry entry, State state, String reason) {
        var job = entry.job;
        entry.job = new CrawlJob(job.id(), job.destination(), state, job.submittedAt(), job.startedAt(),
                Instant.now(), reason, job.progress());
        if (entry.deadline != null) entry.deadline.cancel(false);
        trimRetention(entry.job.finishedAt());
    }

    private void expireRetainedJobs() {
        synchronized (lock) {
            trimRetention(Instant.now());
        }
    }

    private void trimRetention(Instant now) {
        Instant cutoff = now.minus(limits.retention());
        var terminal = jobs.values().stream().filter(entry -> entry.job.state().terminal())
                .sorted(Comparator.comparing(entry -> entry.job.finishedAt())).toList();
        for (int index = 0; index < terminal.size(); index++) {
            var entry = terminal.get(index);
            if (index >= terminal.size() - limits.retainedJobs() && reportBytes <= retainedReportBytes
                    && entry.job.finishedAt().isAfter(cutoff)) break;
            jobs.remove(entry.job.id());
            if (entry.report != null) reportBytes -= entry.report.length;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            // Stopping a job can evict terminal entries, so iterate a snapshot.
            for (Entry entry : List.copyOf(jobs.values())) {
                if (!entry.job.state().terminal()) stop(entry, State.CANCELLED, "Server shutting down.");
            }
            destinations.close();
            workers.shutdownNow();
            timers.shutdownNow();
        }
        try {
            workers.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private final class Entry implements Runnable {
        private final ApprovedDestination destination;
        private final CrawlOptions options;
        private CrawlJob job;
        private byte[] report;
        private Thread runner;
        private ScheduledFuture<?> deadline;
        private long startedNanos;

        private Entry(CrawlJob job, ApprovedDestination destination, CrawlOptions options) {
            this.job = job;
            this.destination = destination;
            this.options = options;
        }

        private void publish(Progress progress) {
            synchronized (lock) {
                if (job.state() == State.RUNNING) {
                    job = new CrawlJob(job.id(), job.destination(), job.state(), job.submittedAt(),
                            job.startedAt(), null, null, progress);
                }
            }
        }

        @Override
        public void run() {
            synchronized (lock) {
                if (job.state() != State.QUEUED) return;
                runner = Thread.currentThread();
                startedNanos = System.nanoTime();
                job = new CrawlJob(job.id(), job.destination(), State.RUNNING, job.submittedAt(),
                        Instant.now(), null, null, job.progress());
                deadline = timers.schedule(() -> {
                    synchronized (lock) {
                        if (job.state() == State.RUNNING) stop(this, State.TIMED_OUT, "Execution deadline exceeded.");
                    }
                }, limits.timeout().toMillis(), TimeUnit.MILLISECONDS);
            }

            State outcome = State.FAILED;
            String reason = "Job execution failed.";
            byte[] completedReport = null;
            try {
                if (!Thread.currentThread().isInterrupted()) {
                    completedReport = work.run(destination, options, this::publish);
                    if (completedReport != null && completedReport.length > Math.min(MAX_REPORT_BYTES, retainedReportBytes)) {
                        throw new ReportTooLarge();
                    }
                    outcome = State.COMPLETED;
                    reason = null;
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (ReportTooLarge exception) {
                reason = "Audit report exceeds the size limit.";
            } catch (Exception exception) {
                // Worker failures do not expose exception details in public job snapshots.
            } finally {
                synchronized (lock) {
                    runner = null;
                    if (job.state() == State.RUNNING) {
                        if (System.nanoTime() - startedNanos >= limits.timeout().toNanos()) {
                            finish(this, State.TIMED_OUT, "Execution deadline exceeded.");
                        } else {
                            if (outcome == State.COMPLETED && history != null) {
                                try {
                                    var completed = new CrawlJob(job.id(), job.destination(), State.COMPLETED,
                                            job.submittedAt(), job.startedAt(), Instant.now(), null, job.progress());
                                    history.complete(completed, options.maxPages(), options.delayMillis(),
                                            CrawlJobConfiguration.MAX_DISCOVERED, CrawlJobConfiguration.MAX_PENDING,
                                            AuditJson.SCHEMA_VERSION, completedReport);
                                    job = completed;
                                    deadline.cancel(false);
                                    trimRetention(completed.finishedAt());
                                    return;
                                } catch (org.springframework.dao.DataAccessException |
                                         org.springframework.transaction.TransactionException exception) {
                                    outcome = State.FAILED;
                                    reason = "Could not persist the audit report.";
                                }
                            }
                            if (outcome == State.COMPLETED && completedReport != null) {
                                report = completedReport;
                                reportBytes += report.length;
                            }
                            finish(this, outcome, reason);
                        }
                    }
                }
            }
        }
    }

    @FunctionalInterface
    interface ReportWork {
        byte[] run(ApprovedDestination destination, CrawlOptions options, Consumer<Progress> progress) throws Exception;
    }

    record CrawlOptions(int maxPages, long delayMillis) {}

    static final class UnknownJob extends IllegalArgumentException {}

    static final class ReportUnavailable extends IllegalStateException {}

    static final class ReportTooLarge extends java.io.IOException {}

    @FunctionalInterface
    public interface Work {
        void run(ApprovedDestination destination) throws Exception;
    }

    public record Limits(int workers, int queueCapacity, Duration timeout, int retainedJobs, Duration retention) {
        public Limits {
            if (workers < 1 || queueCapacity < 1 || retainedJobs < 1 || timeout.toMillis() < 1
                    || retention.toMillis() < 1) {
                throw new IllegalArgumentException("Job limits must be positive.");
            }
        }
    }

    public static final class QueueFullException extends IllegalStateException {
        private QueueFullException() {
            super("The crawl queue is full.");
        }
    }
}
