package com.crawlsight.api.jobs;

import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.persistence.AuditRegressionStore;
import com.crawlsight.persistence.CrawlHistory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Clock;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

final class AuditRegressionWorker implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(AuditRegressionWorker.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AuditRegressionStore store;
    private final CrawlHistory history;
    private final Clock clock;
    private final java.util.concurrent.ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("crawlsight-regression").factory());

    AuditRegressionWorker(AuditRegressionStore store, CrawlHistory history, Clock clock) {
        this.store = store;
        this.history = history;
        this.clock = clock;
    }

    void start() {
        executor.scheduleWithFixedDelay(
                () -> {
                    try {
                        tick();
                    } catch (RuntimeException | IOException exception) {
                        LOG.warn(
                                "Regression processing will retry after the claim expires. ({})",
                                exception.getClass().getSimpleName());
                    }
                },
                0,
                2,
                TimeUnit.SECONDS);
    }

    void tick() throws IOException {
        var claim = store.claim(clock.instant()).orElse(null);
        if (claim == null) return;
        var current = history.report(claim.auditId()).orElse(null);
        if (current == null) return; // Report removal also removes its task.
        var baseline = store.baseline(claim.auditId()).orElse(null);
        if (baseline == null) {
            store.finishWithoutComparison(claim, null, clock.instant());
            return;
        }

        AuditRegressionStore.Result result;
        try {
            result =
                    analyze(
                            JSON.readTree(baseline.payload()),
                            JSON.readTree(current),
                            store.evidenceLimits());
        } catch (JacksonException | IllegalArgumentException exception) {
            store.finishWithoutComparison(
                    claim, "The audit evidence could not be compared.", clock.instant());
            return;
        }
        store.complete(claim, baseline.id(), result, clock.instant());
    }

    private static AuditRegressionStore.Result analyze(
            JsonNode before, JsonNode after, AuditRegressionStore.EvidenceLimits limits)
            throws IOException {
        var analysis = CrawlComparison.standard().analyzeRegression(before, after);
        var counts = new EnumMap<CrawlComparison.Status, Integer>(CrawlComparison.Status.class);
        analysis.comparison()
                .changes()
                .forEach(change -> counts.merge(change.status(), 1, Integer::sum));
        // Store each evidence snapshot once, even when many findings reference the same page.
        var bytes = new ByteArrayOutputStream();
        byte[] payload = null;
        String unavailable = null;
        try (var compressed = new GZIPOutputStream(new BoundedOutput(bytes, limits.compressed()));
                var decoded = new BoundedOutput(compressed, limits.decompressed())) {
            JSON.writeValue(decoded, new Evidence(analysis, before, after));
            compressed.finish();
            payload = bytes.toByteArray();
        } catch (IOException | JacksonException exception) {
            if (!causedBySizeLimit(exception)) throw exception;
            unavailable = "Regression evidence exceeds the per-audit size limit.";
        }
        var confirmed = new HashSet<>(analysis.confirmedRegressionKeys());
        var alerts =
                analysis.comparison().changes().stream()
                        .filter(change -> confirmed.contains(change.key()))
                        .toList();
        return new AuditRegressionStore.Result(
                counts.getOrDefault(CrawlComparison.Status.NEW, 0),
                counts.getOrDefault(CrawlComparison.Status.STILL_PRESENT, 0),
                counts.getOrDefault(CrawlComparison.Status.RESOLVED, 0),
                counts.getOrDefault(CrawlComparison.Status.UNVERIFIED, 0),
                alerts,
                analysis.affectedUrls(),
                payload,
                unavailable);
    }

    private static boolean causedBySizeLimit(Throwable exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof EvidenceTooLarge) return true;
            for (Throwable suppressed : current.getSuppressed()) {
                if (suppressed instanceof EvidenceTooLarge) return true;
            }
        }
        return false;
    }

    private static final class EvidenceTooLarge extends IOException {}

    private static final class BoundedOutput extends OutputStream {
        private final OutputStream target;
        private int available;

        BoundedOutput(OutputStream target, int available) {
            this.target = target;
            this.available = available;
        }

        @Override
        public void write(int value) throws IOException {
            reserve(1);
            target.write(value);
        }

        @Override
        public void write(byte[] bytes, int start, int length) throws IOException {
            reserve(length);
            target.write(bytes, start, length);
        }

        private void reserve(int length) throws EvidenceTooLarge {
            if (length > available) throw new EvidenceTooLarge();
            available -= length;
        }
    }

    private record Evidence(
            CrawlComparison.RegressionAnalysis analysis, JsonNode before, JsonNode after) {}

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
