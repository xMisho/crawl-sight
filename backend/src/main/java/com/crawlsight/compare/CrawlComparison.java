package com.crawlsight.compare;

import com.crawlsight.model.SeoFinding.Key;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

public final class CrawlComparison {
    private CrawlComparison() {}

    public static Result compare(Path beforePath, Path afterPath) throws IOException {
        return compare(AuditSnapshot.read(beforePath), AuditSnapshot.read(afterPath));
    }

    public static Result compare(JsonNode before, JsonNode after) {
        return compare(AuditSnapshot.fromJson(before), AuditSnapshot.fromJson(after));
    }

    private static Result compare(AuditSnapshot before, AuditSnapshot after) {
        var keys = new LinkedHashSet<>(before.findings().keySet());
        keys.addAll(after.findings().keySet());

        List<Change> changes = new ArrayList<>();
        for (Key key : keys) {
            var earlier = before.findings().get(key);
            var later = after.findings().get(key);
            if (later != null) {
                Status status = later.unverified() ? Status.UNVERIFIED
                        : earlier == null ? Status.NEW : Status.STILL_PRESENT;
                changes.add(new Change(status, key, later.message()));
            } else {
                Status status = resolutionVerified(key, after) ? Status.RESOLVED : Status.UNVERIFIED;
                changes.add(new Change(status, key, earlier.message()));
            }
        }
        changes.sort(Comparator.comparing(Change::status)
                .thenComparing(change -> change.key().rule())
                .thenComparing(change -> change.key().source().toASCIIString())
                .thenComparing(change -> change.key().target())
                .thenComparing(change -> change.key().qualifier()));
        OriginMismatch mismatch = before.startOrigin() != null && after.startOrigin() != null
                && !before.startOrigin().equals(after.startOrigin())
                ? new OriginMismatch(before.startOrigin(), after.startOrigin()) : null;
        return new Result(List.copyOf(changes), mismatch);
    }

    private static boolean resolutionVerified(Key key, AuditSnapshot after) {
        JsonNode source = after.successfulHtml(key.source());
        if (source == null) {
            return false;
        }
        return switch (key.rule()) {
            case "MISSING_PAGE_TITLE" -> source.path("title").isString() && !source.path("title").asString().isBlank();
            case "BROKEN_INTERNAL_LINK" -> brokenLinkResolved(source, AuditSnapshot.url(key.target()), after);
            case "HREFLANG_RECIPROCITY" -> reciprocityResolved(key, source, AuditSnapshot.url(key.target()), after);
            case "INVALID_HREFLANG" -> contains(source.path("invalidHreflang"), declaration -> {
                if (!declaration.path("language").isString() || !declaration.path("href").isString()) {
                    throw new IllegalArgumentException("Incomplete invalid hreflang evidence.");
                }
                return declaration.path("language").asString().equals(key.qualifier())
                        && declaration.path("href").asString().equals(key.target());
            }) == Match.ABSENT;
            default -> false;
        };
    }

    private static boolean brokenLinkResolved(JsonNode source, URI target, AuditSnapshot after) {
        Match link = contains(source.path("internalLinks"), url -> AuditSnapshot.url(url.asString("")).equals(target));
        return link == Match.ABSENT || (link == Match.PRESENT && after.successfulResponse(target));
    }

    private static boolean reciprocityResolved(Key key, JsonNode source, URI target, AuditSnapshot after) {
        Match alternate = contains(source.path("hreflang"), declaration -> {
            if (!declaration.path("language").isString()) {
                throw new IllegalArgumentException("Incomplete hreflang evidence.");
            }
            return alternateTarget(declaration).equals(target)
                    && declaration.path("language").asString().toLowerCase(Locale.ROOT).equals(key.qualifier());
        });
        if (alternate == Match.ABSENT) {
            return true;
        }
        JsonNode targetHtml = after.successfulHtml(target);
        return alternate == Match.PRESENT && targetHtml != null
                && contains(targetHtml.path("hreflang"), declaration ->
                        alternateTarget(declaration).equals(key.source())) == Match.PRESENT;
    }

    private static URI alternateTarget(JsonNode declaration) {
        return AuditSnapshot.url(declaration.path("target").asString(""));
    }

    private static Match contains(JsonNode values, Predicate<JsonNode> matches) {
        if (!values.isArray()) {
            return Match.UNKNOWN;
        }
        try {
            for (JsonNode value : values) {
                if (matches.test(value)) {
                    return Match.PRESENT;
                }
            }
            return Match.ABSENT;
        } catch (IllegalArgumentException exception) {
            return Match.UNKNOWN;
        }
    }

    private enum Match { PRESENT, ABSENT, UNKNOWN }

    public enum Status {
        NEW("New"), STILL_PRESENT("Still present"), RESOLVED("Resolved"), UNVERIFIED("Unverified");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Change(Status status, Key key, String message) {}

    public record Result(List<Change> changes, OriginMismatch originMismatch) {}

    public record OriginMismatch(URI before, URI after) {}
}
