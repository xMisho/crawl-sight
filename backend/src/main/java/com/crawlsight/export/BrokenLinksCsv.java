package com.crawlsight.export;

import com.crawlsight.analysis.BrokenLinks;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class BrokenLinksCsv {
    private BrokenLinksCsv() {}

    public static void write(Path destination, List<BrokenLinks.Finding> findings)
            throws IOException {
        try (var writer = CsvFiles.create(destination)) {
            writer.write("source_url,target_url,status_code\r\n");
            for (var finding : findings) {
                CsvFiles.writeRow(
                        writer,
                        finding.source().toString(),
                        finding.target().toString(),
                        Integer.toString(finding.statusCode()));
            }
        }
    }
}
