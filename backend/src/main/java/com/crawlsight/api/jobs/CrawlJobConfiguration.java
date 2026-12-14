package com.crawlsight.api.jobs;

import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.export.AuditJson;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.crawlsight.persistence.CrawlHistory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
    static final int MAX_DISCOVERED = 1000;
    static final int MAX_PENDING = 250;

    @Bean
    CrawlJobService crawlJobs(SiteCrawler crawler, SeoAuditEngine audits, ObjectProvider<CrawlHistory> history,
                              ObjectProvider<ExecutionLease> lease) {
        lease.getIfAvailable();
        return createJobs(new DestinationPolicy(), crawler, audits, history.getIfAvailable());
    }

    @Bean
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    CrawlHistory crawlHistory(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        var completion = new TransactionTemplate(transactions);
        completion.setTimeout(15);
        var boundedJdbc = new JdbcTemplate(java.util.Objects.requireNonNull(jdbc.getDataSource()));
        boundedJdbc.setQueryTimeout(15);
        return new CrawlHistory(boundedJdbc, completion);
    }

    @Bean
    @ConditionalOnProperty(name = "crawlsight.postgres", havingValue = "true")
    ExecutionLease executionLease(CrawlHistory history) throws java.sql.SQLException {
        return new ExecutionLease(history.acquireExecutionLease());
    }

    record ExecutionLease(java.sql.Connection connection) implements AutoCloseable {
        @Override
        public void close() throws java.sql.SQLException {
            CrawlHistory.releaseExecutionLease(connection);
        }
    }

    static CrawlJobService createJobs(DestinationPolicy destinations, SiteCrawler crawler, SeoAuditEngine audits) {
        return createJobs(destinations, crawler, audits, null);
    }

    static CrawlJobService createJobs(DestinationPolicy destinations, SiteCrawler crawler, SeoAuditEngine audits,
                                      CrawlHistory history) {
        var limits = new CrawlJobService.Limits(2, 8, Duration.ofMinutes(2), 20, Duration.ofMinutes(15));
        return new CrawlJobService(destinations, (destination, options, progress) -> {
            var started = Instant.now();
            var crawl = crawler.crawlApproved(destination, options.maxPages(), Duration.ofMillis(options.delayMillis()),
                    MAX_DISCOVERED, MAX_PENDING, progress);
            var finished = Instant.now();
            if (Thread.interrupted()) throw new InterruptedException();
            var findings = audits.audit(crawl);
            var config = new AuditJson.Configuration(options.maxPages(), MAX_DISCOVERED, MAX_PENDING, options.delayMillis());
            var output = new ReportOutput();
            AuditJson.write(output, destination.url(), crawl, findings, new AuditJson.CrawlMetadata(started, finished, config));
            return output.bytes.toByteArray();
        }, limits, CrawlJobService.RETAINED_REPORT_BYTES, history);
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
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Job interrupted.");
            if (length > CrawlJobService.MAX_REPORT_BYTES - bytes.size()) {
                throw new CrawlJobService.ReportTooLarge();
            }
        }
    }
}
