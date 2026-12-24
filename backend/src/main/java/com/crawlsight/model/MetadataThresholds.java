package com.crawlsight.model;

public record MetadataThresholds(
        Integer minTitle, Integer maxTitle, Integer minDescription, Integer maxDescription) {
    public static final MetadataThresholds DEFAULT = new MetadataThresholds(null, null, null, null);

    public MetadataThresholds {
        minTitle = minTitle == null ? 30 : minTitle;
        maxTitle = maxTitle == null ? 60 : maxTitle;
        minDescription = minDescription == null ? 70 : minDescription;
        maxDescription = maxDescription == null ? 160 : maxDescription;
        if (minTitle < 0
                || minDescription < 0
                || maxTitle < minTitle
                || maxDescription < minDescription
                || maxTitle > 1000
                || maxDescription > 1000) {
            throw new IllegalArgumentException(
                    "Metadata length thresholds must be ordered and within 0–1000 characters.");
        }
    }
}
