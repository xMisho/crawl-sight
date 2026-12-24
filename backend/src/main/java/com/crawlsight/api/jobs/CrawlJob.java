package com.crawlsight.api.jobs;

import com.crawlsight.crawler.SiteCrawler.Progress;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

public record CrawlJob(
        UUID id,
        URI destination,
        State state,
        Instant submittedAt,
        Instant startedAt,
        Instant finishedAt,
        String reason,
        Progress progress,
        Integer maxPages,
        @com.fasterxml.jackson.annotation.JsonInclude(
                        com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                ErrorCode errorCode) {
    public enum ErrorCode {
        REPORT_SIZE_LIMIT_EXCEEDED
    }

    public CrawlJob(
            UUID id,
            URI destination,
            State state,
            Instant submittedAt,
            Instant startedAt,
            Instant finishedAt,
            String reason,
            Progress progress,
            Integer maxPages) {
        this(
                id,
                destination,
                state,
                submittedAt,
                startedAt,
                finishedAt,
                reason,
                progress,
                maxPages,
                null);
    }

    public CrawlJob(
            UUID id,
            URI destination,
            State state,
            Instant submittedAt,
            Instant startedAt,
            Instant finishedAt,
            String reason,
            Progress progress) {
        this(id, destination, state, submittedAt, startedAt, finishedAt, reason, progress, null);
    }

    CrawlJob snapshot(
            State state, Instant startedAt, Instant finishedAt, String reason, Progress progress) {
        return snapshot(state, startedAt, finishedAt, reason, progress, null);
    }

    CrawlJob snapshot(
            State state,
            Instant startedAt,
            Instant finishedAt,
            String reason,
            Progress progress,
            ErrorCode code) {
        return new CrawlJob(
                id,
                destination,
                state,
                submittedAt,
                startedAt,
                finishedAt,
                reason,
                progress,
                maxPages,
                code);
    }

    public enum State {
        QUEUED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED,
        TIMED_OUT;

        public boolean terminal() {
            return this != QUEUED && this != RUNNING;
        }
    }
}
