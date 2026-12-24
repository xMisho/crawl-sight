package com.crawlsight.export;

import com.crawlsight.compare.ComparisonReport;
import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.model.SeoFinding.Key;

import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

public final class ComparisonJson {
    private static final ObjectWriter WRITER =
            JsonMapper.builder().build().writerWithDefaultPrettyPrinter();

    private ComparisonJson() {}

    public static void write(Path destination, ComparisonReport report) throws IOException {
        List<Change> changes = new ArrayList<>();
        for (var evidence : report.evidence()) {
            var change = evidence.change();
            changes.add(
                    new Change(
                            change.status(),
                            change.key(),
                            change.message(),
                            change.severity(),
                            change.category(),
                            evidence.before(),
                            evidence.after()));
        }
        var output = new Document(1, report.result().originMismatch(), changes);
        var stream =
                Files.newOutputStream(
                        destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try (stream) {
            WRITER.writeValue(stream, output);
        } catch (IOException | RuntimeException exception) {
            try {
                Files.deleteIfExists(destination);
            } catch (IOException cleanup) {
                exception.addSuppressed(cleanup);
            }
            throw exception;
        }
    }

    private record Document(
            int schemaVersion,
            CrawlComparison.OriginMismatch originMismatch,
            List<Change> changes) {}

    private record Change(
            CrawlComparison.Status status,
            Key key,
            String message,
            String severity,
            String category,
            ComparisonReport.Side before,
            ComparisonReport.Side after) {}
}
