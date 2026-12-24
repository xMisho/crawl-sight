package com.crawlsight.persistence;

public record MonitoringLimits(
        int notificationDays,
        int notificationCount,
        long notificationBytes,
        long evidenceBytes,
        int compressedBytes,
        int decompressedBytes,
        int analysisAttempts) {
    public static final int MAX_COMPRESSED = 16 * 1024 * 1024;
    public static final int MAX_DECOMPRESSED = 32 * 1024 * 1024;

    public MonitoringLimits {
        if (notificationDays < 1
                || notificationCount < 1
                || notificationBytes < 65536
                || evidenceBytes < 1
                || compressedBytes < 1
                || compressedBytes > MAX_COMPRESSED
                || decompressedBytes < 1
                || decompressedBytes > MAX_DECOMPRESSED
                || analysisAttempts < 1
                || analysisAttempts > 100) {
            throw new IllegalArgumentException("Invalid monitoring storage or retry limits.");
        }
    }
}
