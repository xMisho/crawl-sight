package com.crawlsight.api.jobs;

import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.api.jobs.DestinationPolicy.ApprovedDestination;
import com.crawlsight.crawler.CrawlScope;
import com.crawlsight.crawler.SiteCrawler.Progress;
import com.crawlsight.export.AuditJson;
import com.crawlsight.persistence.CrawlHistory;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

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
    private final boolean limitOrigin;
    private final Budget budget;
    private final java.util.Set<URI> executingOrigins = new java.util.HashSet<>();
    private final CrawlJobConfiguration.ExecutionLease lease;
    private int admitting;
    private final Map<UUID, CrawlJob> pendingTerminal = new LinkedHashMap<>();
    private final ScheduledThreadPoolExecutor persistence;
    private static final long PROGRESS_INTERVAL = TimeUnit.SECONDS.toNanos(1);

    public CrawlJobService(DestinationPolicy destinations, Work work, Limits limits) {
        this(
                destinations,
                (destination, options, progress) -> {
                    work.run(destination);
                    return null;
                },
                limits,
                RETAINED_REPORT_BYTES);
    }

    CrawlJobService(
            DestinationPolicy destinations,
            ReportWork work,
            Limits limits,
            int retainedReportBytes) {
        this(destinations, work, limits, retainedReportBytes, null);
    }

    CrawlJobService(
            DestinationPolicy destinations,
            ReportWork work,
            Limits limits,
            int retainedReportBytes,
            CrawlHistory history) {
        this(destinations, work, limits, retainedReportBytes, history, null);
    }

    CrawlJobService(
            DestinationPolicy destinations,
            ReportWork work,
            Limits limits,
            int retainedReportBytes,
            CrawlHistory history,
            CrawlJobConfiguration.ExecutionLease lease) {
        this(destinations, work, limits, retainedReportBytes, history, lease, false);
    }

    CrawlJobService(
            DestinationPolicy destinations,
            ReportWork work,
            Limits limits,
            int retainedReportBytes,
            CrawlHistory history,
            CrawlJobConfiguration.ExecutionLease lease,
            boolean limitOrigin) {
        this(
                destinations,
                work,
                limits,
                retainedReportBytes,
                history,
                lease,
                limitOrigin,
                Budget.DEFAULT);
    }

    CrawlJobService(
            DestinationPolicy destinations,
            ReportWork work,
            Limits limits,
            int retainedReportBytes,
            CrawlHistory history,
            CrawlJobConfiguration.ExecutionLease lease,
            boolean limitOrigin,
            Budget budget) {
        this.lease = lease;
        this.budget = budget;
        this.history = history;
        this.limitOrigin = limitOrigin;
        this.work = Objects.requireNonNull(work);
        this.limits = Objects.requireNonNull(limits);
        if (retainedReportBytes < 1)
            throw new IllegalArgumentException("Report retention must be positive.");
        this.retainedReportBytes = retainedReportBytes;
        this.destinations =
                new DestinationAdmission(
                        Objects.requireNonNull(destinations), 2, 4, Duration.ofSeconds(3));
        workers =
                new ThreadPoolExecutor(
                        limits.workers(),
                        limits.workers(),
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(limits.queueCapacity()),
                        Thread.ofPlatform().name("crawlsight-job-", 0).factory());
        timers =
                new ScheduledThreadPoolExecutor(
                        1, Thread.ofPlatform().name("crawlsight-job-timer").factory());
        timers.setRemoveOnCancelPolicy(true);
        persistence =
                history == null
                        ? null
                        : new ScheduledThreadPoolExecutor(
                                1,
                                Thread.ofPlatform().name("crawlsight-job-persistence").factory());
        if (persistence != null) {
            persistence.scheduleWithFixedDelay(this::flushTerminal, 0, 250, TimeUnit.MILLISECONDS);
            if (lease != null)
                persistence.scheduleWithFixedDelay(this::pruneExpired, 0, 1, TimeUnit.MINUTES);
        }
        long sweepMillis = Math.min(limits.retention().toMillis(), 1000);
        timers.scheduleWithFixedDelay(
                this::expireRetainedJobs, sweepMillis, sweepMillis, TimeUnit.MILLISECONDS);
    }

    public CrawlJob submit(URI url) {
        return submit(url, new CrawlOptions(20, 1000));
    }

    CrawlJob submit(URI url, CrawlOptions options) {
        return submit(url, options, null, null, false).orElseThrow();
    }

    void submitSchedule(CrawlSchedule schedule, Instant now) {
        submit(schedule.destination(), schedule.options(), schedule, now, false);
    }

    Optional<CrawlJob> runSchedule(CrawlSchedule schedule, Instant now) {
        return submit(schedule.destination(), schedule.options(), schedule, now, true);
    }

    void validateSchedule(CrawlSchedule schedule) {
        budget.checkPages(schedule.options().maxPages());
        validateScope(schedule.destination(), schedule.options().scope());
        destinations.approve(schedule.destination());
    }

    private void validateScope(URI url, CrawlScope scope) {
        if (!com.crawlsight.crawler.CrawlUrls.isHttpUrlWithoutCredentials(url)) {
            throw new IllegalArgumentException(
                    "Enter an absolute HTTP(S) URL without credentials.");
        }
        if (scope.rules(url).seeds(url).size() > budget.maxPending()) {
            throw new IllegalArgumentException("Seeds exceed the frontier budget.");
        }
    }

    private Optional<CrawlJob> submit(
            URI url, CrawlOptions options, CrawlSchedule schedule, Instant now, boolean manualRun) {
        synchronized (lock) {
            requireOpen();
        }
        budget.checkPages(options.maxPages());
        options =
                new CrawlOptions(
                        options.maxPages(),
                        options.delayMillis(),
                        budget.maxDiscovered(),
                        budget.maxPending(),
                        options.scope());
        validateScope(url, options.scope());
        ApprovedDestination destination = destinations.approve(url);
        UUID id = schedule == null || manualRun ? UUID.randomUUID() : schedule.jobId();
        var job =
                new CrawlJob(
                        id,
                        destination.url(),
                        State.QUEUED,
                        schedule == null ? Instant.now() : now,
                        null,
                        null,
                        null,
                        EMPTY_PROGRESS,
                        options.maxPages());
        var entry = new Entry(job, destination, options);
        if (history == null) {
            synchronized (lock) {
                requireOpen();
                requireOriginCapacity(job.destination());
                dispatch(entry);
            }
            return Optional.of(job);
        }
        synchronized (lock) {
            if (limitOrigin
                    && executingOrigins.contains(job.destination().resolve("/"))
                    && jobs.values().stream()
                            .noneMatch(
                                    active ->
                                            !active.job.state().terminal()
                                                    && active.job
                                                            .destination()
                                                            .resolve("/")
                                                            .equals(
                                                                    job.destination()
                                                                            .resolve("/")))) {
                throw new CrawlHistory.OriginBusy();
            }
        }
        reserveAdmission();
        try {
            if (schedule == null && !limitOrigin && options.scope().equals(CrawlScope.DEFAULT)) {
                history.enqueue(
                        job,
                        options.maxPages(),
                        options.delayMillis(),
                        options.maxDiscovered(),
                        options.maxPending());
            } else if (!history.enqueue(
                    job,
                    options.maxPages(),
                    options.delayMillis(),
                    options.maxDiscovered(),
                    options.maxPending(),
                    schedule,
                    manualRun,
                    limitOrigin,
                    options.scope())) {
                return Optional.empty();
            }
            synchronized (lock) {
                if (!closed && (lease == null || !lease.lost())) {
                    if (!jobs.containsKey(job.id())) dispatch(entry);
                    return Optional.of(job);
                }
            }
            if (lease != null && lease.lost()) throw new ExecutionUnavailable();
            history.terminal(
                    job.snapshot(
                            State.CANCELLED,
                            null,
                            Instant.now(),
                            "Server shutting down.",
                            job.progress()));
            throw new IllegalStateException("The job service is shutting down.");
        } finally {
            releaseAdmission();
        }
    }

    void resumeScheduled(CrawlHistory.QueuedScheduleJob queued) {
        CrawlJob job = queued.job();
        synchronized (lock) {
            if (jobs.containsKey(job.id())) return;
        }
        reserveAdmission();
        try {
            budget.checkPages(job.maxPages());
            var options =
                    new CrawlOptions(
                            job.maxPages(),
                            queued.delayMillis(),
                            queued.maxDiscovered(),
                            queued.maxPending(),
                            queued.scope());
            if (options.maxDiscovered() > budget.maxDiscovered()
                    || options.maxPending() > budget.maxPending()) {
                throw new BudgetExceeded("Stored frontier exceeds the current crawl budget.");
            }
            var destination = destinations.approve(job.destination());
            synchronized (lock) {
                requireOpen();
                if (!jobs.containsKey(job.id())) {
                    requireOriginCapacity(job.destination());
                    dispatch(new Entry(job, destination, options));
                }
            }
        } catch (BudgetExceeded exception) {
            history.update(
                    job.snapshot(
                            State.FAILED,
                            null,
                            Instant.now(),
                            exception.getMessage(),
                            job.progress()),
                    State.QUEUED);
        } catch (DestinationPolicy.ProhibitedDestinationException exception) {
            history.update(
                    job.snapshot(
                            State.FAILED,
                            null,
                            Instant.now(),
                            "Scheduled destination is no longer permitted.",
                            job.progress()),
                    State.QUEUED);
        } finally {
            releaseAdmission();
        }
    }

    private void requireOriginCapacity(URI destination) {
        var origin = destination.resolve("/");
        if (limitOrigin
                && (executingOrigins.contains(origin)
                        || jobs.values().stream()
                                .anyMatch(
                                        entry ->
                                                !entry.job.state().terminal()
                                                        && entry.job
                                                                .destination()
                                                                .resolve("/")
                                                                .equals(origin)))) {
            throw new CrawlHistory.OriginBusy();
        }
    }

    private void reserveAdmission() {
        synchronized (lock) {
            requireOpen();
            int capacity = workers.getQueue().remainingCapacity();
            if (admitting >= capacity || pendingTerminal.size() >= limits.retainedJobs())
                throw new QueueFullException();
            admitting++;
        }
    }

    private void releaseAdmission() {
        synchronized (lock) {
            admitting--;
            lock.notifyAll();
        }
    }

    private void dispatch(Entry entry) {
        jobs.put(entry.job.id(), entry);
        try {
            workers.execute(entry);
        } catch (RejectedExecutionException exception) {
            jobs.remove(entry.job.id());
            throw new QueueFullException();
        }
    }

    public Optional<CrawlJob> find(UUID id) {
        synchronized (lock) {
            Entry entry = jobs.get(id);
            if (entry != null && (history == null || entry.job.state() != State.COMPLETED))
                return Optional.of(entry.job);
        }
        return history == null ? Optional.empty() : history.find(id);
    }

    public List<CrawlJob> list() {
        if (history == null) {
            synchronized (lock) {
                return jobs.values().stream().map(entry -> entry.job).toList();
            }
        }
        var recent = history.recent();
        synchronized (lock) {
            return recent.stream()
                    .map(
                            job -> {
                                Entry live = jobs.get(job.id());
                                return live == null ? job : live.job;
                            })
                    .toList();
        }
    }

    public Optional<CrawlJob> cancel(UUID id) {
        CrawlJob result;
        synchronized (lock) {
            Entry entry = jobs.get(id);
            if (entry != null && !entry.job.state().terminal()) {
                stop(entry, State.CANCELLED, "Cancellation requested.");
            }
            result = entry == null ? null : entry.job;
        }
        if (result == null)
            return history == null
                    ? Optional.empty()
                    : history.cancelUndispatched(id, Instant.now());
        if (history != null && result.state() == State.COMPLETED) return history.find(id);
        if (history != null && result.state() == State.CANCELLED) persistTerminal(result);
        return Optional.of(result);
    }

    byte[] report(UUID id) {
        synchronized (lock) {
            var entry = jobs.get(id);
            if (entry != null) {
                if (entry.report != null) return entry.report;
                if (entry.job.state() != State.COMPLETED || history == null)
                    throw new ReportUnavailable(entry.job.errorCode());
            }
        }
        if (history == null) throw new UnknownJob();
        var job = history.find(id).orElseThrow(UnknownJob::new);
        if (job.state() != State.COMPLETED) throw new ReportUnavailable(job.errorCode());
        return history.report(id).orElseThrow(ReportUnavailable::new);
    }

    private void pruneExpired() {
        if (lease.lost()) return;
        try {
            history.pruneExpired(Instant.now());
        } catch (DataAccessException | TransactionException exception) {
            // Retry on the next scheduled run.
        }
    }

    private void flushTerminal() {
        List<CrawlJob> pending;
        synchronized (lock) {
            pending = List.copyOf(pendingTerminal.values());
        }
        for (var job : pending) persistTerminal(job);
    }

    private void persistTerminal(CrawlJob job) {
        if (lease != null && lease.lost()) return;
        try {
            boolean written = history.terminal(job);
            boolean preferStoredState =
                    !written
                            && history.find(job.id())
                                    .map(stored -> stored.state() != job.state())
                                    .orElse(true);
            synchronized (lock) {
                if (preferStoredState && pendingTerminal.get(job.id()) == job)
                    jobs.remove(job.id());
                pendingTerminal.remove(job.id());
            }
        } catch (DataAccessException | TransactionException exception) {
            // Keep the snapshot for the next flush.
        }
    }

    private void requireOpen() {
        if (lease != null && lease.lost()) throw new ExecutionUnavailable();
        if (closed) throw new IllegalStateException("The job service is shutting down.");
    }

    private void stop(Entry entry, State state, String reason) {
        if (entry.completing) return;
        if (entry.job.state() == State.QUEUED) workers.remove(entry);
        finish(entry, state, reason);
        if (entry.runner != null) entry.runner.interrupt();
    }

    private void finish(Entry entry, State state, String reason) {
        finish(entry, state, reason, null);
    }

    private void finish(Entry entry, State state, String reason, CrawlJob.ErrorCode code) {
        var job = entry.job;
        entry.job =
                job.snapshot(state, job.startedAt(), Instant.now(), reason, job.progress(), code);
        if (history != null) pendingTerminal.put(job.id(), entry.job);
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
        var terminal =
                jobs.values().stream()
                        .filter(entry -> entry.job.state().terminal())
                        .sorted(Comparator.comparing(entry -> entry.job.finishedAt()))
                        .toList();
        for (int index = 0; index < terminal.size(); index++) {
            var entry = terminal.get(index);
            if (pendingTerminal.containsKey(entry.job.id())) continue;
            if (index >= terminal.size() - limits.retainedJobs()
                    && reportBytes <= retainedReportBytes
                    && entry.job.finishedAt().isAfter(cutoff)) break;
            jobs.remove(entry.job.id());
            if (entry.report != null) reportBytes -= entry.report.length;
        }
    }

    void leaseLost() {
        synchronized (lock) {
            for (Entry entry : List.copyOf(jobs.values())) {
                if (!entry.job.state().terminal() && !entry.completing) {
                    stop(entry, State.FAILED, "PostgreSQL execution ownership was lost.");
                }
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            // Stopping a job can evict terminal entries, so iterate a snapshot.
            for (Entry entry : List.copyOf(jobs.values())) {
                if (!entry.job.state().terminal())
                    stop(entry, State.CANCELLED, "Server shutting down.");
            }
            destinations.close();
            workers.shutdown();
            timers.shutdownNow();
        }
        try {
            if (history != null) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                synchronized (lock) {
                    while (admitting > 0 && System.nanoTime() < deadline) {
                        TimeUnit.NANOSECONDS.timedWait(
                                lock, Math.max(1, deadline - System.nanoTime()));
                    }
                }
            }
            workers.awaitTermination(history == null ? 5 : 20, TimeUnit.SECONDS);
            if (persistence != null) {
                persistence.shutdown();
                persistence.awaitTermination(5, TimeUnit.SECONDS);
                flushTerminal();
            }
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
        private boolean completing;
        private ScheduledFuture<?> deadline;
        private long startedNanos;
        private long lastProgressWrite;

        private Entry(CrawlJob job, ApprovedDestination destination, CrawlOptions options) {
            this.job = job;
            this.destination = destination;
            this.options = options;
        }

        private void publish(Progress progress) {
            CrawlJob snapshot = null;
            synchronized (lock) {
                if (job.state() != State.RUNNING) return;
                job = job.snapshot(job.state(), job.startedAt(), null, null, progress);
                long now = System.nanoTime();
                if (history != null && now - lastProgressWrite >= PROGRESS_INTERVAL) {
                    lastProgressWrite = now;
                    snapshot = job;
                }
            }
            if (snapshot != null) history.progress(snapshot);
        }

        @Override
        public void run() {
            CrawlJob running;
            var origin = job.destination().resolve("/");
            synchronized (lock) {
                if (job.state() != State.QUEUED || (lease != null && lease.lost())) return;
                if (limitOrigin && !executingOrigins.add(origin)) {
                    finish(this, State.FAILED, "Previous crawl of this origin is still stopping.");
                    return;
                }
                runner = Thread.currentThread();
                startedNanos = System.nanoTime();
                job = job.snapshot(State.RUNNING, Instant.now(), null, null, job.progress());
                running = job;
                lastProgressWrite = startedNanos - PROGRESS_INTERVAL;
                deadline =
                        timers.schedule(
                                () -> {
                                    synchronized (lock) {
                                        if (job.state() == State.RUNNING)
                                            stop(
                                                    this,
                                                    State.TIMED_OUT,
                                                    "Execution deadline exceeded.");
                                    }
                                },
                                limits.timeout().toMillis(),
                                TimeUnit.MILLISECONDS);
            }

            State outcome = State.FAILED;
            CrawlJob.ErrorCode code = null;
            String reason = "Job execution failed.";
            byte[] completedReport = null;
            try {
                if ((history == null || history.update(running, State.QUEUED))
                        && !Thread.currentThread().isInterrupted()) {
                    completedReport = work.run(destination, options, this::publish);
                    if (completedReport != null
                            && completedReport.length
                                    > Math.min(MAX_REPORT_BYTES, retainedReportBytes)) {
                        throw new ReportTooLarge();
                    }
                    outcome = State.COMPLETED;
                    reason = null;
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (ReportTooLarge exception) {
                code = CrawlJob.ErrorCode.REPORT_SIZE_LIMIT_EXCEEDED;
                reason = "Audit report exceeds the size limit.";
            } catch (Exception exception) {
                // Worker failures do not expose exception details in public job snapshots.
            } finally {
                try {
                    finalizeWork(outcome, reason, code, completedReport);
                } finally {
                    synchronized (lock) {
                        if (limitOrigin) executingOrigins.remove(origin);
                    }
                }
            }
        }

        private void finalizeWork(
                State outcome, String reason, CrawlJob.ErrorCode code, byte[] completedReport) {
            CrawlJob completed;
            synchronized (lock) {
                runner = null;
                if (job.state() != State.RUNNING) return;
                if (System.nanoTime() - startedNanos >= limits.timeout().toNanos()) {
                    finish(this, State.TIMED_OUT, "Execution deadline exceeded.");
                    return;
                }
                if (outcome != State.COMPLETED || history == null) {
                    if (outcome == State.COMPLETED && completedReport != null) {
                        report = completedReport;
                        reportBytes += report.length;
                    }
                    finish(this, outcome, reason, code);
                    return;
                }
                // Claim completion before releasing the lock. Cancellation and crawl timeout
                // can win before this point. The database transaction decides the result afterward.
                completing = true;
                deadline.cancel(false);
                completed =
                        job.snapshot(
                                State.COMPLETED,
                                job.startedAt(),
                                Instant.now(),
                                null,
                                job.progress());
            }

            boolean saved = false;
            String failure = "Could not persist the audit report.";
            try {
                if (lease == null || !lease.lost()) {
                    history.completeRunning(completed, AuditJson.SCHEMA_VERSION, completedReport);
                    saved = true;
                }
            } catch (CrawlHistory.StorageQuotaExceeded exception) {
                failure = exception.getMessage();
            } catch (DataAccessException | TransactionException exception) {
                // Surface a stable failure reason in the job snapshot.
            } finally {
                synchronized (lock) {
                    completing = false;
                    if (saved) {
                        job = completed;
                        jobs.remove(job.id());
                    } else {
                        finish(this, State.FAILED, failure);
                    }
                }
            }
        }
    }

    @FunctionalInterface
    interface ReportWork {
        byte[] run(
                ApprovedDestination destination, CrawlOptions options, Consumer<Progress> progress)
                throws Exception;
    }

    enum Preset {
        SMALL(50),
        MEDIUM(250),
        LARGE(1000);

        final int pages;

        Preset(int pages) {
            this.pages = pages;
        }
    }

    static int pageBudget(Integer maxPages, Preset preset) {
        if (maxPages != null && preset != null)
            throw new IllegalArgumentException("Specify maxPages or preset.");
        return preset == null ? (maxPages == null ? 20 : maxPages) : preset.pages;
    }

    Budget budget() {
        return budget;
    }

    record Budget(int maxPages, int maxDiscovered, int maxPending, int timeoutSeconds) {
        static final Budget DEFAULT = new Budget(50, 1000, 250, 120);

        Budget {
            if (maxPages < 1
                    || maxPages > 1000
                    || maxDiscovered < maxPages
                    || maxDiscovered > 10000
                    || maxPending < 1
                    || maxPending > Math.min(maxDiscovered, 2000)
                    || timeoutSeconds < 1
                    || timeoutSeconds > 3600) {
                throw new IllegalArgumentException("Invalid server crawl budget.");
            }
        }

        void checkPages(int pages) {
            if (pages > maxPages) throw new BudgetExceeded("Use maxPages 1–" + maxPages + ".");
        }
    }

    static final class BudgetExceeded extends IllegalArgumentException {
        BudgetExceeded(String message) {
            super(message);
        }
    }

    public record CrawlOptions(
            int maxPages, long delayMillis, int maxDiscovered, int maxPending, CrawlScope scope) {
        public CrawlOptions(int maxPages, long delayMillis, CrawlScope scope) {
            this(
                    maxPages,
                    delayMillis,
                    Budget.DEFAULT.maxDiscovered(),
                    Budget.DEFAULT.maxPending(),
                    scope);
        }

        public CrawlOptions(int maxPages, long delayMillis) {
            this(maxPages, delayMillis, CrawlScope.DEFAULT);
        }

        public CrawlOptions {
            if (scope == null) scope = CrawlScope.DEFAULT;
            if (maxPages < 1 || maxPages > 1000 || delayMillis < 100 || delayMillis > 10_000) {
                throw new IllegalArgumentException(
                        "Use maxPages 1–1000 and delayMillis 100–10000.");
            }
        }
    }

    static final class ExecutionUnavailable extends IllegalStateException {}

    static final class UnknownJob extends IllegalArgumentException {}

    static final class ReportUnavailable extends IllegalStateException {
        final CrawlJob.ErrorCode code;

        ReportUnavailable() {
            this(null);
        }

        ReportUnavailable(CrawlJob.ErrorCode code) {
            this.code = code;
        }
    }

    static final class ReportTooLarge extends java.io.IOException {}

    @FunctionalInterface
    public interface Work {
        void run(ApprovedDestination destination) throws Exception;
    }

    public record Limits(
            int workers,
            int queueCapacity,
            Duration timeout,
            int retainedJobs,
            Duration retention) {
        public Limits {
            if (workers < 1
                    || queueCapacity < 1
                    || retainedJobs < 1
                    || timeout.toMillis() < 1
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
