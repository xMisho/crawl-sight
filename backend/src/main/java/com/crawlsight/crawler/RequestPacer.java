package com.crawlsight.crawler;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class RequestPacer {
    private final Map<URI, OriginState> origins = new HashMap<>();

    synchronized Session open(URI startUrl, Duration delay) {
        long delayNanos = delay.toNanos();
        URI origin = startUrl.resolve("/");
        OriginState state = origins.computeIfAbsent(origin, ignored -> new OriginState());
        state.delays.merge(delayNanos, 1, Integer::sum);
        state.activeDelay = state.delays.lastKey();
        return new Session(origin, state, delayNanos);
    }

    private static final class OriginState {
        private final ReentrantLock lock = new ReentrantLock(true);
        private final NavigableMap<Long, Integer> delays = new TreeMap<>();
        private volatile long activeDelay;
        private long completedAt;
        private long previousDelay;
    }

    final class Session implements AutoCloseable {
        private final URI origin;
        private final OriginState state;
        private final long delay;

        private Session(URI origin, OriginState state, long delay) {
            this.origin = origin;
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
                    state.completedAt = System.nanoTime();
                    state.previousDelay = state.activeDelay;
                }
            } finally {
                state.lock.unlock();
            }
        }

        private long remainingDelay() {
            long gap = Math.max(state.previousDelay, state.activeDelay);
            return gap - (System.nanoTime() - state.completedAt);
        }

        @Override
        public void close() {
            synchronized (RequestPacer.this) {
                state.delays.computeIfPresent(delay, (ignored, count) -> count == 1 ? null : count - 1);
                if (state.delays.isEmpty()) {
                    origins.remove(origin);
                } else {
                    state.activeDelay = state.delays.lastKey();
                }
            }
        }
    }

    @FunctionalInterface
    interface Request<T> {
        T execute() throws IOException, InterruptedException;
    }
}
