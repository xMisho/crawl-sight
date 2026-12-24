package com.crawlsight.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.crawlsight.analysis.HreflangReciprocity.InvalidDeclaration;
import com.crawlsight.model.PageInspection.InvalidHreflang;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class InvalidHreflangCsvTest {
    private static final String HEADER = "source_url,language,raw_target,reason\r\n";

    @TempDir Path directory;

    @Test
    void escapesRawValuesAndKeepsFormulaLikeInputsAsText() throws Exception {
        var report = directory.resolve("invalid.csv");
        var invalid = new InvalidHreflang("=test", " +SUM(\"a,b\")", "Unknown language");
        InvalidHreflangCsv.write(
                report,
                List.of(new InvalidDeclaration(URI.create("https://example.test/"), invalid)));

        assertEquals(
                HEADER
                        + "\"https://example.test/\",\"'=test\",\"' +SUM(\"\"a,b\"\")\",\"Unknown"
                        + " language\"\r\n",
                Files.readString(report));
    }

    @Test
    void writesHeaderOnlyWhenEmptyAndPreservesExistingReport() throws Exception {
        var report = directory.resolve("invalid.csv");
        InvalidHreflangCsv.write(report, List.of());
        assertThrows(
                FileAlreadyExistsException.class,
                () -> InvalidHreflangCsv.write(report, List.of()));
        assertEquals(HEADER, Files.readString(report));
    }
}
