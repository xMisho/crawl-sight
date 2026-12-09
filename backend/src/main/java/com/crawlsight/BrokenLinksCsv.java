package com.crawlsight;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

final class BrokenLinksCsv {
    private BrokenLinksCsv() {}

    static void write(Path destination, List<BrokenLinks.Finding> findings) throws IOException {
        try (var writer = CsvFiles.create(destination)) {
            writer.write("source_url,target_url,status_code\r\n");
            for (var finding : findings) {
                CsvFiles.writeRow(writer, finding.source().toString(), finding.target().toString(),
                        Integer.toString(finding.statusCode()));
            }
        }
    }
}
