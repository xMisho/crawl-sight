package com.crawlsight.api.jobs;

import com.crawlsight.crawler.CrawlUrls;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record CrawlSchedule(
        UUID id,
        URI destination,
        CrawlJobService.CrawlOptions options,
        Recurrence recurrence,
        int intervalSeconds,
        Instant dueAt) {
    public CrawlSchedule {
        Objects.requireNonNull(id);
        Objects.requireNonNull(options);
        Objects.requireNonNull(dueAt);
        if (destination == null
                || destination.toString().length() > 4096
                || !CrawlUrls.isHttpUrlWithoutCredentials(destination)) {
            throw new IllegalArgumentException(
                    "Provide an absolute HTTP(S) crawl URL without credentials.");
        }
        if (!switch (Objects.requireNonNull(recurrence)) {
            case DAILY -> intervalSeconds == 86400;
            case WEEKLY -> intervalSeconds == 604800;
            case CUSTOM -> intervalSeconds >= 900 && intervalSeconds <= 2592000;
        }) {
            throw new IllegalArgumentException(
                    "Custom intervals must be between 15 minutes and 30 days.");
        }
    }

    public UUID jobId() {
        return UUID.nameUUIDFromBytes(
                (id + ":" + dueAt).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public Instant nextAfter(Instant now) {
        long elapsed = java.time.Duration.between(dueAt, now).toSeconds();
        return dueAt.plusSeconds((Math.floorDiv(elapsed, intervalSeconds) + 1) * intervalSeconds);
    }

    public enum Recurrence {
        DAILY,
        WEEKLY,
        CUSTOM
    }
}
