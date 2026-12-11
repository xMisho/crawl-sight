package com.crawlsight.api.jobs;

import com.crawlsight.api.jobs.CrawlJob.State;
import com.crawlsight.api.jobs.DestinationPolicy.ApprovedDestination;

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

public final class CrawlJobService implements AutoCloseable {
    private final Object lock = new Object();
    private final Map<UUID, Entry> jobs = new LinkedHashMap<>();
    private final DestinationPolicy destinations;
    private final Work work;
    private final Limits limits;
    private final ThreadPoolExecutor workers;
    private final ScheduledThreadPoolExecutor timers;
    private boolean closed;

    public CrawlJobService(DestinationPolicy destinations, Work work, Limits limits) {
        this.destinations = Objects.requireNonNull(destinations);
        this.work = Objects.requireNonNull(work);
        this.limits = Objects.requireNonNull(limits);
        workers = new ThreadPoolExecutor(limits.workers(), limits.workers(), 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(limits.queueCapacity()),
                Thread.ofPlatform().name("crawlsight-job-", 0).factory());
        timers = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("crawlsight-job-timer").factory());
        timers.setRemoveOnCancelPolicy(true);
        long sweepMillis = Math.min(limits.retention().toMillis(), 1000);
        timers.scheduleWithFixedDelay(this::expireRetainedJobs, sweepMillis, sweepMillis, TimeUnit.MILLISECONDS);
    }

    public CrawlJob submit(URI url) {
        synchronized (lock) {
            requireOpen();
        }
        ApprovedDestination destination = destinations.approve(url);
        synchronized (lock) {
            requireOpen();
            var job = new CrawlJob(UUID.randomUUID(), destination.url(), State.QUEUED, Instant.now(), null, null, null);
            var entry = new Entry(job, destination);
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
            return entry == null ? Optional.empty() : Optional.of(entry.job);
        }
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
                Instant.now(), reason);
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
        jobs.values().removeIf(entry -> entry.job.state().terminal()
                && !entry.job.finishedAt().isAfter(cutoff));
        var terminal = jobs.values().stream().filter(entry -> entry.job.state().terminal())
                .sorted(Comparator.comparing(entry -> entry.job.finishedAt())).toList();
        for (int index = 0; index < terminal.size() - limits.retainedJobs(); index++) {
            jobs.remove(terminal.get(index).job.id());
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
        private CrawlJob job;
        private Thread runner;
        private ScheduledFuture<?> deadline;
        private long startedNanos;

        private Entry(CrawlJob job, ApprovedDestination destination) {
            this.job = job;
            this.destination = destination;
        }

        @Override
        public void run() {
            synchronized (lock) {
                if (job.state() != State.QUEUED) return;
                runner = Thread.currentThread();
                startedNanos = System.nanoTime();
                job = new CrawlJob(job.id(), job.destination(), State.RUNNING, job.submittedAt(),
                        Instant.now(), null, null);
                deadline = timers.schedule(() -> {
                    synchronized (lock) {
                        if (job.state() == State.RUNNING) stop(this, State.TIMED_OUT, "Execution deadline exceeded.");
                    }
                }, limits.timeout().toMillis(), TimeUnit.MILLISECONDS);
            }

            State outcome = State.FAILED;
            try {
                if (!Thread.currentThread().isInterrupted()) {
                    work.run(destination);
                    outcome = State.COMPLETED;
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (Exception exception) {
                // Worker failures do not expose exception details in public job snapshots.
            } finally {
                synchronized (lock) {
                    runner = null;
                    if (job.state() == State.RUNNING) {
                        if (System.nanoTime() - startedNanos >= limits.timeout().toNanos()) {
                            finish(this, State.TIMED_OUT, "Execution deadline exceeded.");
                        } else {
                            finish(this, outcome, outcome == State.FAILED ? "Job execution failed." : null);
                        }
                    }
                }
            }
        }
    }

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
