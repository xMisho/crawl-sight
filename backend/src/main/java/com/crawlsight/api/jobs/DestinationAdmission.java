package com.crawlsight.api.jobs;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class DestinationAdmission implements AutoCloseable {
    private final DestinationPolicy policy;
    private final Duration timeout;
    private final ThreadPoolExecutor resolvers;

    DestinationAdmission(
            DestinationPolicy policy, int workers, int queueCapacity, Duration timeout) {
        this.policy = policy;
        this.timeout = timeout;
        resolvers =
                new ThreadPoolExecutor(
                        workers,
                        workers,
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(queueCapacity),
                        Thread.ofPlatform().daemon().name("crawlsight-dns-", 0).factory());
    }

    DestinationPolicy.ApprovedDestination approve(URI url) {
        var task = new FutureTask<>(() -> policy.approve(url));
        try {
            resolvers.execute(task);
        } catch (RejectedExecutionException exception) {
            throw new Unavailable("Destination validation is busy or shutting down.");
        }
        try {
            return task.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            throw new Unavailable("Destination validation timed out.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Destination validation was interrupted.");
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof IllegalArgumentException invalid) throw invalid;
            throw new Unavailable("Destination validation failed.");
        } catch (java.util.concurrent.CancellationException exception) {
            throw new Unavailable("Destination validation was cancelled.");
        } finally {
            task.cancel(true);
            resolvers.remove(task);
        }
    }

    @Override
    public void close() {
        for (var queued : resolvers.shutdownNow()) {
            ((FutureTask<?>) queued).cancel(false);
        }
    }

    static final class Unavailable extends IllegalStateException {
        private Unavailable(String message) {
            super(message);
        }
    }
}
