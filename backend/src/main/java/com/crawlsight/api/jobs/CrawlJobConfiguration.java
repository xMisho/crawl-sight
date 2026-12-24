package com.crawlsight.api.jobs;

import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.export.AuditJson;
import com.crawlsight.persistence.CrawlHistory;
import com.crawlsight.persistence.MonitoringLimits;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class CrawlJobConfiguration {
    @Bean
    CrawlJobService crawlJobs(
            SiteCrawler crawler,
            SeoAuditEngine audits,
            ObjectProvider<CrawlHistory> history,
            ObjectProvider<ExecutionLease> lease,
            ObjectProvider<DestinationPolicy> destinationPolicy,
            @Value("${crawlsight.crawl.max-pages:50}") int maxPages,
            @Value("${crawlsight.crawl.max-discovered:1000}") int maxDiscovered,
            @Value("${crawlsight.crawl.max-pending:250}") int maxPending,
            @Value("${crawlsight.crawl.timeout-seconds:120}") int timeoutSeconds) {
        return createJobs(
                destinationPolicy.getIfAvailable(DestinationPolicy::new),
                crawler,
                audits,
                history.getIfAvailable(),
                lease.getIfAvailable(),
                new CrawlJobService.Budget(maxPages, maxDiscovered, maxPending, timeoutSeconds));
    }

    @Bean
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    CrawlHistory crawlHistory(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            @Value("${crawlsight.storage.retention-days:30}") int retentionDays,
            @Value("${crawlsight.storage.max-jobs:10000}") int maxJobs,
            @Value("${crawlsight.storage.max-reports:1000}") int maxReports,
            @Value("${crawlsight.storage.max-report-bytes:536870912}") long maxReportBytes) {
        var completion = new TransactionTemplate(transactions);
        completion.setTimeout(15);
        var boundedJdbc = new JdbcTemplate(java.util.Objects.requireNonNull(jdbc.getDataSource()));
        boundedJdbc.setQueryTimeout(15);
        return new CrawlHistory(
                boundedJdbc,
                completion,
                new CrawlHistory.StorageLimits(
                        Duration.ofDays(retentionDays), maxJobs, maxReports, maxReportBytes));
    }

    @Bean
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    ExecutionLease executionLease(CrawlHistory history) throws java.sql.SQLException {
        return new ExecutionLease(history.acquireExecutionLease());
    }

    @Bean(initMethod = "start")
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    CrawlScheduler crawlScheduler(
            CrawlHistory history, CrawlJobService jobs, ObjectProvider<java.time.Clock> clock) {
        return new CrawlScheduler(history, jobs, clock.getIfAvailable(java.time.Clock::systemUTC));
    }

    @Bean(initMethod = "start")
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    AuditRegressionWorker auditRegressionWorker(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            CrawlHistory history,
            ExecutionLease lease,
            ObjectProvider<java.time.Clock> clock,
            @Value("${crawlsight.monitoring.notification-days:30}") int notificationDays,
            @Value("${crawlsight.monitoring.notification-count:10000}") int notificationCount,
            @Value("${crawlsight.monitoring.notification-bytes:33554432}") long notificationBytes,
            @Value("${crawlsight.monitoring.evidence-bytes:268435456}") long evidenceBytes,
            @Value("${crawlsight.monitoring.compressed-bytes:16777216}") int compressedBytes,
            @Value("${crawlsight.monitoring.decompressed-bytes:33554432}") int decompressedBytes,
            @Value("${crawlsight.monitoring.analysis-attempts:5}") int analysisAttempts) {
        var bounded = new JdbcTemplate(java.util.Objects.requireNonNull(jdbc.getDataSource()));
        bounded.setQueryTimeout(15);
        var transaction = new TransactionTemplate(transactions);
        transaction.setTimeout(15);
        var store =
                new com.crawlsight.persistence.AuditRegressionStore(bounded, transaction, history);
        var executionClock = clock.getIfAvailable(java.time.Clock::systemUTC);
        history.configureMonitoring(
                new MonitoringLimits(
                        notificationDays,
                        notificationCount,
                        notificationBytes,
                        evidenceBytes,
                        compressedBytes,
                        decompressedBytes,
                        analysisAttempts),
                executionClock.instant());
        return new AuditRegressionWorker(store, history, executionClock);
    }

    static final class ExecutionLease implements AutoCloseable {
        private final java.sql.Connection connection;
        private final java.util.concurrent.ScheduledExecutorService monitor =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("crawlsight-postgres-lease").factory());
        private volatile boolean lost;

        ExecutionLease(java.sql.Connection connection) throws java.sql.SQLException {
            this.connection = connection;
            try {
                connection.setNetworkTimeout(Runnable::run, 5000);
            } catch (java.sql.SQLException exception) {
                try {
                    CrawlHistory.releaseExecutionLease(connection);
                } catch (java.sql.SQLException releaseFailure) {
                    exception.addSuppressed(releaseFailure);
                }
                throw exception;
            }
        }

        void watch(Runnable onLoss) {
            monitor.scheduleWithFixedDelay(
                    () -> {
                        synchronized (this) {
                            try {
                                if (CrawlHistory.ownsExecutionLease(connection)) return;
                            } catch (java.sql.SQLException exception) {
                                // A failed probe cannot establish ownership.
                            }
                            lost = true;
                            monitor.shutdown();
                        }
                        onLoss.run();
                    },
                    0,
                    1,
                    java.util.concurrent.TimeUnit.SECONDS);
        }

        boolean lost() {
            return lost;
        }

        @Override
        public synchronized void close() throws java.sql.SQLException {
            monitor.shutdownNow();
            if (!connection.isClosed()) {
                CrawlHistory.releaseExecutionLease(connection);
            }
        }
    }

    static CrawlJobService createJobs(
            DestinationPolicy destinations, SiteCrawler crawler, SeoAuditEngine audits) {
        return createJobs(destinations, crawler, audits, null, null);
    }

    static CrawlJobService createJobs(
            DestinationPolicy destinations,
            SiteCrawler crawler,
            SeoAuditEngine audits,
            CrawlHistory history,
            ExecutionLease lease) {
        return createJobs(
                destinations, crawler, audits, history, lease, CrawlJobService.Budget.DEFAULT);
    }

    static CrawlJobService createJobs(
            DestinationPolicy destinations,
            SiteCrawler crawler,
            SeoAuditEngine audits,
            CrawlHistory history,
            ExecutionLease lease,
            CrawlJobService.Budget budget) {
        var limits =
                new CrawlJobService.Limits(
                        2,
                        8,
                        Duration.ofSeconds(budget.timeoutSeconds()),
                        20,
                        Duration.ofMinutes(15));
        var jobs =
                new CrawlJobService(
                        destinations,
                        (destination, options, progress) -> {
                            var started = Instant.now();
                            var crawl =
                                    crawler.crawlApproved(
                                            destination,
                                            options.maxPages(),
                                            Duration.ofMillis(options.delayMillis()),
                                            options.maxDiscovered(),
                                            options.maxPending(),
                                            progress,
                                            options.scope());
                            var finished = Instant.now();
                            if (Thread.interrupted()) throw new InterruptedException();
                            var findings = audits.audit(crawl, options.scope());
                            var config =
                                    new AuditJson.Configuration(
                                            options.maxPages(),
                                            options.maxDiscovered(),
                                            options.maxPending(),
                                            options.delayMillis(),
                                            options.scope());
                            var output = new ReportOutput();
                            try {
                                AuditJson.write(
                                        output,
                                        destination.url(),
                                        crawl,
                                        findings,
                                        new AuditJson.CrawlMetadata(started, finished, config));
                            } catch (tools.jackson.core.JacksonException failure) {
                                // Jackson wraps output stream failures. Preserve only our known
                                // public size error.
                                if (failure.getCause()
                                        instanceof CrawlJobService.ReportTooLarge limit)
                                    throw limit;
                                throw failure;
                            }
                            return output.bytes.toByteArray();
                        },
                        limits,
                        CrawlJobService.RETAINED_REPORT_BYTES,
                        history,
                        lease,
                        true,
                        budget);
        if (lease != null) lease.watch(jobs::leaseLost);
        return jobs;
    }

    private static final class ReportOutput extends OutputStream {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        @Override
        public void write(int value) throws IOException {
            reserve(1);
            bytes.write(value);
        }

        @Override
        public void write(byte[] source, int offset, int length) throws IOException {
            reserve(length);
            bytes.write(source, offset, length);
        }

        private void reserve(int length) throws IOException {
            if (Thread.currentThread().isInterrupted())
                throw new InterruptedIOException("Job interrupted.");
            if (length > CrawlJobService.MAX_REPORT_BYTES - bytes.size()) {
                throw new CrawlJobService.ReportTooLarge();
            }
        }
    }
}
