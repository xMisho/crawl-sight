package com.crawlsight.http;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

class HttpFetcherTest {
    private static final URI ORIGIN = URI.create("https://example.test/");

    @Test
    void closingTwiceIsSafeAndFetchingAfterCloseFails() {
        var session = new HttpFetcher().openSession(ORIGIN, Duration.ofMillis(1));
        session.close();
        session.close();

        assertThrows(IllegalStateException.class, () -> session.fetch(ORIGIN, 100));
    }

    @Test
    void rejectsAnotherHostPortOrSchemeBeforeSending() {
        var fetcher = new HttpFetcher();
        try (var session = fetcher.openSession(ORIGIN, Duration.ofMillis(1))) {
            for (String url :
                    new String[] {
                        "https://other.test/", "https://example.test:8443/", "http://example.test/"
                    }) {
                assertThrows(
                        IllegalArgumentException.class, () -> session.fetch(URI.create(url), 100));
            }
        }
    }

    @Test
    void rejectsNonPositiveSessionDelays() {
        var fetcher = new HttpFetcher();
        assertThrows(
                IllegalArgumentException.class, () -> fetcher.openSession(ORIGIN, Duration.ZERO));
        assertThrows(
                IllegalArgumentException.class,
                () -> fetcher.openSession(ORIGIN, Duration.ofMillis(-1)));
    }
}
