package com.crawlsight;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

final class HreflangCsv {
    private HreflangCsv() {}

    static void write(Path destination, List<HreflangReciprocity.Finding> findings) throws IOException {
        try (var writer = Files.newBufferedWriter(destination, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW)) {
            writer.write("outcome,language,source_url,target_url\r\n");
            for (var finding : findings) {
                writeRow(writer, finding.outcome().label(), spreadsheetText(finding.language()),
                        finding.source().toString(), finding.target().toString());
            }
        }
    }

    private static void writeRow(BufferedWriter writer, String... fields) throws IOException {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write('"');
            writer.write(fields[i].replace("\"", "\"\""));
            writer.write('"');
        }
        writer.write("\r\n");
    }

    private static String spreadsheetText(String value) {
        String trimmed = value.stripLeading();
        if (!trimmed.isEmpty() && "=+-@＝＋－＠".indexOf(trimmed.charAt(0)) >= 0) {
            return "'" + value;
        }
        return value;
    }
}
