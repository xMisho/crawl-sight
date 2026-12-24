package com.crawlsight.api.jobs;

import com.crawlsight.persistence.CrawlHistory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class CrawlScheduler implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CrawlScheduler.class);
    private static final int BATCH_SIZE = 8;

    private final CrawlHistory history;
    private final CrawlJobService jobs;
    private final Clock clock;
    private final java.util.concurrent.ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("crawlsight-scheduler").factory());

    CrawlScheduler(CrawlHistory history, CrawlJobService jobs, Clock clock) {
        this.history = history;
        this.jobs = jobs;
        this.clock = clock;
    }

    void start() {
        executor.scheduleWithFixedDelay(this::poll, 0, 5, TimeUnit.SECONDS);
    }

    private void poll() {
        try {
            tick();
        } catch (RuntimeException exception) {
            LOG.warn(
                    "Crawl scheduling sweep could not finish; the next sweep will retry. ({})",
                    exception.getClass().getSimpleName());
        }
    }

    void tick() {
        var now = clock.instant();
        try {
            for (var queued : history.queuedScheduleJobs(now, BATCH_SIZE)) {
                try {
                    jobs.resumeScheduled(queued);
                } catch (DestinationAdmission.Unavailable exception) {
                    if (queued.attempts() >= 4) {
                        var job = queued.job();
                        history.update(
                                job.snapshot(
                                        CrawlJob.State.FAILED,
                                        null,
                                        now,
                                        "Destination validation remained unavailable after five"
                                                + " recovery attempts.",
                                        job.progress()),
                                CrawlJob.State.QUEUED);
                    } else {
                        history.deferRecovery(queued, now, true);
                    }
                } catch (CrawlHistory.OriginBusy exception) {
                    history.deferRecovery(queued, now, false);
                }
            }
            for (var schedule : history.dueSchedules(now, BATCH_SIZE)) {
                try {
                    jobs.submitSchedule(schedule, now);
                } catch (CrawlJobService.BudgetExceeded exception) {
                    history.recordAdmissionFailure(
                            schedule, now, "CRAWL_BUDGET_EXCEEDED", exception.getMessage(), false);
                } catch (DestinationPolicy.ProhibitedDestinationException exception) {
                    history.recordAdmissionFailure(
                            schedule,
                            now,
                            "DESTINATION_PROHIBITED",
                            "Scheduled destination is not permitted.",
                            true);
                } catch (DestinationAdmission.Unavailable exception) {
                    history.recordAdmissionFailure(
                            schedule,
                            now,
                            "DESTINATION_VALIDATION_UNAVAILABLE",
                            "Destination validation is temporarily unavailable.",
                            false);
                } catch (CrawlHistory.OriginBusy exception) {
                    history.recordAdmissionFailure(
                            schedule,
                            now,
                            "ORIGIN_BUSY",
                            "The origin already has an active crawl.",
                            false);
                } catch (CrawlJobService.QueueFullException exception) {
                    history.recordAdmissionFailure(
                            schedule, now, "QUEUE_FULL", "The crawl queue is full.", false);
                } catch (CrawlHistory.StorageQuotaExceeded exception) {
                    history.recordAdmissionFailure(
                            schedule,
                            now,
                            "JOB_STORAGE_FULL",
                            "The crawl job quota is full.",
                            false);
                }
            }
        } catch (CrawlJobService.QueueFullException | CrawlHistory.StorageQuotaExceeded exception) {
            // Capacity exhaustion leaves the due occurrence eligible.
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
