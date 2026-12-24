package com.crawlsight.http;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

final class RequestPacer {
    private final Map<URI, OriginState> origins = new HashMap<>();

    private final LongSupplier nanoTime;

    RequestPacer() {
        this(System::nanoTime);
    }

    RequestPacer(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    synchronized Session open(URI origin, Duration delay) {
        long delayNanos = delay.toNanos();
        long now = nanoTime.getAsLong();
        origins.values()
                .removeIf(
                        state ->
                                state.delays.isEmpty()
                                        && (state.previousDelay == 0
                                                || now - state.completedAt >= state.previousDelay));
        OriginState state = origins.computeIfAbsent(origin, ignored -> new OriginState());
        state.delays.merge(delayNanos, 1, Integer::sum);
        state.activeDelay = state.delays.lastKey();
        return new Session(state, delayNanos);
    }

    private static final class OriginState {
        private final ReentrantLock lock = new ReentrantLock(true);
        private final NavigableMap<Long, Integer> delays = new TreeMap<>();
        private volatile long activeDelay;
        private long completedAt;
        private long previousDelay;
    }

    final class Session implements AutoCloseable {
        private final OriginState state;
        private final long delay;

        private Session(OriginState state, long delay) {
            this.state = state;
            this.delay = delay;
        }

        <T> T request(Request<T> action) throws IOException, InterruptedException {
            state.lock.lockInterruptibly();
            try {
                if (state.previousDelay != 0) {
                    long remaining = remainingDelay();
                    while (remaining > 0) {
                        Thread.sleep(Duration.ofNanos(remaining));
                        remaining = remainingDelay();
                    }
                }
                try {
                    return action.execute();
                } finally {
                    state.completedAt = nanoTime.getAsLong();
                    state.previousDelay = state.activeDelay;
                }
            } finally {
                state.lock.unlock();
            }
        }

        private long remainingDelay() {
            long gap = Math.max(state.previousDelay, state.activeDelay);
            return gap - (nanoTime.getAsLong() - state.completedAt);
        }

        @Override
        public void close() {
            synchronized (RequestPacer.this) {
                state.delays.computeIfPresent(
                        delay, (ignored, count) -> count == 1 ? null : count - 1);
                state.activeDelay = state.delays.isEmpty() ? 0 : state.delays.lastKey();
            }
        }
    }

    @FunctionalInterface
    interface Request<T> {
        T execute() throws IOException, InterruptedException;
    }
}
