package com.crawlsight.crawler;

import com.google.re2j.Pattern;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public record CrawlScope(
        String subdirectory,
        Integer maxDepth,
        List<String> additionalSeeds,
        List<String> includePaths,
        List<String> excludePaths,
        List<String> includeRegex,
        List<String> excludeRegex,
        List<String> excludeParameters,
        Boolean removeTrackingParameters,
        Integer maxRedirectHops,
        Integer maxQueryVariantsPerPath,
        SitemapDiscovery.Options sitemaps,
        com.crawlsight.model.MetadataThresholds metadataThresholds,
        @com.fasterxml.jackson.annotation.JsonInclude(
                        com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                Integer architectureDepthThreshold) {
    public CrawlScope(
            String subdirectory,
            Integer maxDepth,
            List<String> additionalSeeds,
            List<String> includePaths,
            List<String> excludePaths,
            List<String> includeRegex,
            List<String> excludeRegex,
            List<String> excludeParameters,
            Boolean removeTrackingParameters,
            Integer maxRedirectHops,
            Integer maxQueryVariantsPerPath,
            SitemapDiscovery.Options sitemaps,
            com.crawlsight.model.MetadataThresholds metadataThresholds) {
        this(
                subdirectory,
                maxDepth,
                additionalSeeds,
                includePaths,
                excludePaths,
                includeRegex,
                excludeRegex,
                excludeParameters,
                removeTrackingParameters,
                maxRedirectHops,
                maxQueryVariantsPerPath,
                sitemaps,
                metadataThresholds,
                null);
    }

    public int effectiveArchitectureDepth() {
        return architectureDepthThreshold == null ? 3 : architectureDepthThreshold;
    }

    public CrawlScope(
            String subdirectory,
            Integer maxDepth,
            List<String> additionalSeeds,
            List<String> includePaths,
            List<String> excludePaths,
            List<String> includeRegex,
            List<String> excludeRegex,
            List<String> excludeParameters,
            Boolean removeTrackingParameters,
            Integer maxRedirectHops,
            Integer maxQueryVariantsPerPath,
            SitemapDiscovery.Options sitemaps) {
        this(
                subdirectory,
                maxDepth,
                additionalSeeds,
                includePaths,
                excludePaths,
                includeRegex,
                excludeRegex,
                excludeParameters,
                removeTrackingParameters,
                maxRedirectHops,
                maxQueryVariantsPerPath,
                sitemaps,
                null);
    }

    public CrawlScope(
            String subdirectory,
            Integer maxDepth,
            List<String> additionalSeeds,
            List<String> includePaths,
            List<String> excludePaths,
            List<String> includeRegex,
            List<String> excludeRegex,
            List<String> excludeParameters,
            Boolean removeTrackingParameters,
            Integer maxRedirectHops,
            Integer maxQueryVariantsPerPath) {
        this(
                subdirectory,
                maxDepth,
                additionalSeeds,
                includePaths,
                excludePaths,
                includeRegex,
                excludeRegex,
                excludeParameters,
                removeTrackingParameters,
                maxRedirectHops,
                maxQueryVariantsPerPath,
                null);
    }

    public static final CrawlScope DEFAULT =
            new CrawlScope(null, null, null, null, null, null, null, null, false, 0, null);
    private static final Set<String> TRACKING =
            Set.of(
                    "utm_source",
                    "utm_medium",
                    "utm_campaign",
                    "utm_term",
                    "utm_content",
                    "utm_id",
                    "gclid",
                    "fbclid",
                    "msclkid");

    public CrawlScope {
        if (architectureDepthThreshold != null
                && (architectureDepthThreshold < 1 || architectureDepthThreshold > 100)) {
            throw new IllegalArgumentException("Use architectureDepthThreshold 1–100.");
        }
        if (Integer.valueOf(3).equals(architectureDepthThreshold))
            architectureDepthThreshold = null;
        if (metadataThresholds == null)
            metadataThresholds = com.crawlsight.model.MetadataThresholds.DEFAULT;
        if (sitemaps == null) sitemaps = SitemapDiscovery.Options.DEFAULT;
        removeTrackingParameters = Boolean.TRUE.equals(removeTrackingParameters);
        if (maxRedirectHops == null) maxRedirectHops = 0;
        if (subdirectory != null) subdirectory = pathPrefix(subdirectory);
        if (maxDepth != null && (maxDepth < 0 || maxDepth > 100)) {
            throw new IllegalArgumentException("Use maxDepth 0–100.");
        }
        if (maxRedirectHops < 0 || maxRedirectHops > 10) {
            throw new IllegalArgumentException("Use maxRedirectHops 0–10.");
        }
        if (maxQueryVariantsPerPath != null
                && (maxQueryVariantsPerPath < 1 || maxQueryVariantsPerPath > 1000)) {
            throw new IllegalArgumentException("Use maxQueryVariantsPerPath 1–1000.");
        }
        additionalSeeds = bounded(additionalSeeds, 16, 4096);
        includePaths = bounded(includePaths, 16, 256).stream().map(CrawlScope::pathPrefix).toList();
        excludePaths = bounded(excludePaths, 16, 256).stream().map(CrawlScope::pathPrefix).toList();
        includeRegex = bounded(includeRegex, 16, 256);
        excludeRegex = bounded(excludeRegex, 16, 256);
        includeRegex.forEach(CrawlScope::compile);
        excludeRegex.forEach(CrawlScope::compile);
        excludeParameters =
                bounded(excludeParameters, 32, 128).stream().distinct().sorted().toList();
    }

    private static Pattern compile(String expression) {
        try {
            return Pattern.compile(expression);
        } catch (com.google.re2j.PatternSyntaxException exception) {
            throw new IllegalArgumentException(
                    "Invalid or unsupported crawl regular expression.", exception);
        }
    }

    private static List<String> bounded(List<String> values, int count, int length) {
        if (values == null) return List.of();
        if (values.size() > count
                || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > length)) {
            throw new IllegalArgumentException(
                    "Crawl option list exceeds its bounds or contains a blank value.");
        }
        return List.copyOf(values);
    }

    private static String pathPrefix(String path) {
        if (!path.startsWith("/")
                || path.startsWith("//")
                || path.length() > 256
                || path.indexOf('?') >= 0
                || path.indexOf('#') >= 0
                || path.indexOf('%') >= 0
                || path.indexOf('\\') >= 0
                || !URI.create(path).normalize().getPath().equals(path)) {
            throw new IllegalArgumentException("Use an absolute, normalized path prefix.");
        }
        return path.endsWith("/") && path.length() > 1
                ? path.substring(0, path.length() - 1)
                : path;
    }

    public Rules rules(URI start) {
        return new Rules(CrawlUrls.normalize(start).resolve("/"));
    }

    public final class Rules {
        private final URI origin;
        private final List<Pattern> includes =
                includeRegex.stream().map(CrawlScope::compile).toList();
        private final List<Pattern> excludes =
                excludeRegex.stream().map(CrawlScope::compile).toList();
        private final Set<String> parameters = Set.copyOf(excludeParameters);

        private Rules(URI origin) {
            this.origin = origin;
        }

        public List<URI> seeds(URI start) {
            sitemaps.validateOrigin(start);
            var seeds = new ArrayList<URI>();
            seeds.add(normalize(start));
            for (String extra : additionalSeeds) seeds.add(normalize(URI.create(extra)));
            for (URI seed : seeds) {
                if (rejection(seed, 0) != null) {
                    throw new IllegalArgumentException(
                            "Every seed must be within the approved origin and crawl filters.");
                }
            }
            var unique = seeds.stream().distinct().toList();
            if (maxQueryVariantsPerPath != null
                    && unique.stream()
                            .filter(url -> url.getRawQuery() != null)
                            .collect(Collectors.groupingBy(URI::getRawPath, Collectors.counting()))
                            .values()
                            .stream()
                            .anyMatch(count -> count > maxQueryVariantsPerPath)) {
                throw new IllegalArgumentException("Seeds exceed the query variant limit.");
            }
            return unique;
        }

        public URI observedTarget(URI url) {
            if (!CrawlUrls.isHttpUrlWithoutCredentials(url)
                    || !origin.equals(CrawlUrls.normalize(url).resolve("/"))) return url;
            return normalize(url);
        }

        public URI normalize(URI url) {
            if (!CrawlUrls.isHttpUrlWithoutCredentials(url)) {
                throw new IllegalArgumentException(
                        "Use absolute HTTP(S) URLs without credentials.");
            }
            URI normalized = CrawlUrls.normalize(url);
            String query = normalized.getRawQuery();
            if (query == null || (!removeTrackingParameters && parameters.isEmpty()))
                return normalized;
            var kept =
                    java.util.Arrays.stream(query.split("&", -1))
                            .filter(
                                    part -> {
                                        int separator = part.indexOf('=');
                                        String name =
                                                URLDecoder.decode(
                                                        separator < 0
                                                                ? part
                                                                : part.substring(0, separator),
                                                        StandardCharsets.UTF_8);
                                        return !parameters.contains(name)
                                                && !(removeTrackingParameters
                                                        && TRACKING.contains(
                                                                name.toLowerCase(Locale.ROOT)));
                                    })
                            .collect(Collectors.joining("&"));
            if (query.equals(kept)) return normalized;
            String uri = normalized.toString();
            return URI.create(
                    uri.substring(0, uri.indexOf('?')) + (kept.isEmpty() ? "" : "?" + kept));
        }

        public String rejection(URI url, int depth) {
            if (!origin.equals(url.resolve("/"))) return "ORIGIN";
            if (url.toString().length() > 4096) return "URL_LENGTH";
            if (maxDepth != null && depth > maxDepth) return "DEPTH";
            String path = url.getPath();
            if (subdirectory != null
                    && (!matchesPrefix(path, subdirectory)
                            || !matchesPrefix(
                                    url.getRawPath(), URI.create(subdirectory).toASCIIString())
                            || path.contains("%")
                            || path.contains("\\")
                            || java.util.Arrays.stream(path.split("/"))
                                    .anyMatch(p -> p.equals(".") || p.equals(".."))))
                return "SUBDIRECTORY";
            String target =
                    url.getRawPath() + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery());
            if (excludePaths.stream().anyMatch(p -> matchesPrefix(path, p))
                    || excludes.stream().anyMatch(p -> p.matcher(target).find())) return "EXCLUDE";
            if ((!includePaths.isEmpty() || !includes.isEmpty())
                    && includePaths.stream().noneMatch(p -> matchesPrefix(path, p))
                    && includes.stream().noneMatch(p -> p.matcher(target).find())) return "INCLUDE";
            return null;
        }
    }

    private static boolean matchesPrefix(String path, String prefix) {
        return prefix.equals("/") || path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
