package com.crawlsight.export;

import com.crawlsight.analysis.HreflangReciprocity.InvalidDeclaration;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class InvalidHreflangCsv {
    private InvalidHreflangCsv() {}

    public static void write(Path destination, List<InvalidDeclaration> findings)
            throws IOException {
        try (var writer = CsvFiles.create(destination)) {
            writer.write("source_url,language,raw_target,reason\r\n");
            for (var finding : findings) {
                var declaration = finding.declaration();
                CsvFiles.writeRow(
                        writer,
                        finding.source().toString(),
                        CsvFiles.spreadsheetText(declaration.language()),
                        CsvFiles.spreadsheetText(declaration.href()),
                        declaration.reason());
            }
        }
    }
}
