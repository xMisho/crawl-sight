package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class DestinationAdmissionTest {
    @Test
    void timesOutBusyResolutionAndRemovesTimedOutQueuedRequests() throws Exception {
        URI url = URI.create("https://example.com/");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var lookups = new AtomicInteger();
        var address = InetAddress.getByName("8.8.8.8");
        try (var admission =
                new DestinationAdmission(
                        new DestinationPolicy(
                                host -> {
                                    lookups.incrementAndGet();
                                    entered.countDown();
                                    // Simulates a native resolver that cannot be interrupted.
                                    try {
                                        while (release.getCount() > 0) {
                                            try {
                                                release.await();
                                            } catch (InterruptedException ignored) {
                                                // The occupied resolver slot remains bounded until
                                                // this lookup returns.
                                            }
                                        }
                                        return List.of(address);
                                    } finally {
                                        finished.countDown();
                                    }
                                }),
                        1,
                        1,
                        Duration.ofMillis(150))) {
            assertThrows(DestinationAdmission.Unavailable.class, () -> admission.approve(url));
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            for (int index = 0; index < 2; index++) {
                var failure =
                        assertThrows(
                                DestinationAdmission.Unavailable.class,
                                () -> admission.approve(url));
                assertEquals("Destination validation timed out.", failure.getMessage());
            }
            release.countDown();
            assertTrue(finished.await(1, TimeUnit.SECONDS));
            assertEquals(1, lookups.get());
        } finally {
            release.countDown();
        }
    }
}
