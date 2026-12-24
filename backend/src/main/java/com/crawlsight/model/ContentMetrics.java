package com.crawlsight.model;

import java.util.List;

public record ContentMetrics(
        int titleCount,
        int descriptionCount,
        int titleLength,
        int descriptionLength,
        int wordCount,
        String fingerprint,
        int missingAltCount,
        List<String> missingAltImages,
        String language,
        String languageProblem,
        boolean soft404Indicator) {}
