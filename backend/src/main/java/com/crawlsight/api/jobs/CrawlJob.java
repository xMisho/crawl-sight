package com.crawlsight.api.jobs;

import com.crawlsight.crawler.SiteCrawler.Progress;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

public record CrawlJob(UUID id, URI destination, State state, Instant submittedAt, Instant startedAt,
                       Instant finishedAt, String reason, Progress progress) {
    public enum State {
        QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED, TIMED_OUT;

        public boolean terminal() {
            return this != QUEUED && this != RUNNING;
        }
    }
}
