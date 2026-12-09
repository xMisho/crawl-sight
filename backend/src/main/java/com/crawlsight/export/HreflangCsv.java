package com.crawlsight.export;

import com.crawlsight.analysis.HreflangReciprocity;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class HreflangCsv {
    private HreflangCsv() {}

    public static void write(Path destination, List<HreflangReciprocity.Finding> findings) throws IOException {
        try (var writer = CsvFiles.create(destination)) {
            writer.write("outcome,language,source_url,target_url\r\n");
            for (var finding : findings) {
                CsvFiles.writeRow(writer, finding.outcome().label(), spreadsheetText(finding.language()),
                        finding.source().toString(), finding.target().toString());
            }
        }
    }

    private static String spreadsheetText(String value) {
        String trimmed = value.stripLeading();
        if (!trimmed.isEmpty() && "=+-@＝＋－＠".indexOf(trimmed.charAt(0)) >= 0) {
            return "'" + value;
        }
        return value;
    }
}
