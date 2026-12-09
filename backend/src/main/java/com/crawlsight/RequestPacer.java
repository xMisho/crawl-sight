package com.crawlsight;

import java.time.Duration;

final class RequestPacer {
    private final long delayNanos;
    private long completedAt;

    RequestPacer(Duration delay) {
        delayNanos = delay.toNanos();
    }

    void requestCompleted() {
        completedAt = System.nanoTime();
    }

    void awaitNextRequest() throws InterruptedException {
        long remaining = delayNanos - (System.nanoTime() - completedAt);
        while (remaining > 0) {
            Thread.sleep(Duration.ofNanos(remaining));
            remaining = delayNanos - (System.nanoTime() - completedAt);
        }
    }
}
