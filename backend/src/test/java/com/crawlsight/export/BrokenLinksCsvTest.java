package com.crawlsight.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.crawlsight.analysis.BrokenLinks;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class BrokenLinksCsvTest {
    private static final String HEADER = "source_url,target_url,status_code\r\n";

    @TempDir Path directory;

    @Test
    void quotesCommaContainingUrlsAndWritesOneRowPerSource() throws Exception {
        Path report = directory.resolve("broken.csv");
        URI target = URI.create("https://example.test/missing?q=a,b");
        BrokenLinksCsv.write(
                report,
                List.of(
                        new BrokenLinks.Finding(URI.create("https://example.test/a"), target, 404),
                        new BrokenLinks.Finding(
                                URI.create("https://example.test/b"), target, 404)));

        assertEquals(
                HEADER
                        + "\"https://example.test/a\",\"https://example.test/missing?q=a,b\",\"404\"\r\n"
                        + "\"https://example.test/b\",\"https://example.test/missing?q=a,b\",\"404\"\r\n",
                Files.readString(report));
    }

    @Test
    void writesHeaderOnlyForEmptyFindingsAndRejectsOverwrite() throws Exception {
        Path report = directory.resolve("empty.csv");
        BrokenLinksCsv.write(report, List.of());
        assertThrows(
                FileAlreadyExistsException.class, () -> BrokenLinksCsv.write(report, List.of()));
        assertEquals(HEADER, Files.readString(report));
    }
}
