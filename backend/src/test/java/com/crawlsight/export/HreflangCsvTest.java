package com.crawlsight.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.crawlsight.analysis.HreflangReciprocity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class HreflangCsvTest {
    @TempDir Path directory;

    @Test
    void quotesCsvFieldsAndKeepsFormulaLikeLanguageValuesAsText() throws Exception {
        Path report = directory.resolve("findings.csv");
        var finding =
                new HreflangReciprocity.Finding(
                        HreflangReciprocity.Outcome.UNVERIFIED,
                        URI.create("https://example.test/en?q=a,b"),
                        URI.create("https://example.test/tr"),
                        "=SUM(\"1,2\")");

        HreflangCsv.write(report, List.of(finding));

        assertEquals(
                "outcome,language,source_url,target_url\r\n"
                    + "\"target not"
                    + " verified\",\"'=SUM(\"\"1,2\"\")\",\"https://example.test/en?q=a,b\",\"https://example.test/tr\"\r\n",
                Files.readString(report));
    }

    @Test
    void writesHeaderForNoFindingsAndPreservesExistingReports() throws Exception {
        Path report = directory.resolve("empty.csv");
        HreflangCsv.write(report, List.of());
        assertThrows(FileAlreadyExistsException.class, () -> HreflangCsv.write(report, List.of()));
        assertEquals("outcome,language,source_url,target_url\r\n", Files.readString(report));
    }
}
