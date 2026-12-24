package com.crawlsight.export;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class CsvFiles {
    private CsvFiles() {}

    static BufferedWriter create(Path destination) throws IOException {
        return Files.newBufferedWriter(
                destination, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW);
    }

    static void writeRow(BufferedWriter writer, String... fields) throws IOException {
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

    static String spreadsheetText(String value) {
        String trimmed = value.stripLeading();
        if (value.startsWith("\t")
                || value.startsWith("\r")
                || value.startsWith("\n")
                || (!trimmed.isEmpty() && "=+-@＝＋－＠".indexOf(trimmed.charAt(0)) >= 0)) {
            return "'" + value;
        }
        return value;
    }
}
