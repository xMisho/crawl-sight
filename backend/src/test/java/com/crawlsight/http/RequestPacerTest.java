package com.crawlsight.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

class RequestPacerTest {
    @Test
    void expiredIdleOriginDoesNotDelayNextSession() throws Exception {
        URI origin = URI.create("https://example.test/");
        var clock = new AtomicLong();
        var pacer = new RequestPacer(clock::get);

        try (var first = pacer.open(origin, Duration.ofMillis(100))) {
            assertEquals("first", first.request(() -> "first"));
        }
        clock.set(Duration.ofMillis(100).toNanos());

        assertTimeoutPreemptively(
                Duration.ofSeconds(1),
                () -> {
                    try (var next = pacer.open(origin, Duration.ofSeconds(10))) {
                        assertEquals("next", next.request(() -> "next"));
                    }
                });
    }
}
