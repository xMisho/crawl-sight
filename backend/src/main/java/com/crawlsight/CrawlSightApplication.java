package com.crawlsight;

import com.crawlsight.analysis.BrokenLinks;
import com.crawlsight.analysis.HreflangReciprocity;
import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.api.ApiServer;
import com.crawlsight.compare.CrawlComparison;
import com.crawlsight.crawler.SiteCrawler;
import com.crawlsight.export.AuditJson;
import com.crawlsight.export.BrokenLinksCsv;
import com.crawlsight.export.ComparisonJson;
import com.crawlsight.export.HreflangCsv;
import com.crawlsight.export.InvalidHreflangCsv;
import com.crawlsight.inspection.PageInspector;
import com.crawlsight.model.PageInspection;
import com.crawlsight.model.SeoFinding;
import com.crawlsight.viewer.ReportViewer;

import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@SpringBootApplication
public class CrawlSightApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("serve")) {
            int exitCode = ApiServer.start(args);
            if (exitCode != 0) {
                System.exit(exitCode);
            }
            return;
        }
        if (args.length > 0 && args[0].equals("view")) {
            int exitCode = startViewer(args);
            if (exitCode != 0) {
                System.exit(exitCode);
            }
            return;
        }
        if (args.length > 0 && args[0].equals("compare")) {
            int exitCode = compareReports(args);
            if (exitCode != 0) {
                System.exit(exitCode);
            }
            return;
        }
        boolean crawl = args.length > 0 && args[0].equals("crawl");
        if (crawl ? args.length < 3 || args.length % 2 == 0 : args.length != 1) {
            System.err.println("Usage: java -jar " + Release.JAR + " <url>");
            System.err.println(
                    "   or: java -jar "
                            + Release.JAR
                            + " crawl <url> <max-pages> [--delay-ms <milliseconds>] [--csv <path>]"
                            + " [--broken-links-csv <path>] [--max-discovered <n>] [--max-pending"
                            + " <n>] [--json <path>] [--invalid-hreflang-csv <path>]");
            System.err.println(
                    "   or: java -jar "
                            + Release.JAR
                            + " compare <before.json> <after.json> [--json <path>]");
            System.err.println("   or: java -jar " + Release.JAR + " view [port]");
            System.err.println("   or: java -jar " + Release.JAR + " serve [--postgres] [port]");
            System.exit(2);
        }

        try (var context =
                new SpringApplicationBuilder(CrawlSightApplication.class)
                        .web(WebApplicationType.NONE)
                        .bannerMode(Banner.Mode.OFF)
                        .properties("logging.level.root=ERROR")
                        .run("--spring.main.web-application-type=none")) {
            if (crawl) {
                int maxPages = parseLimit(args[2]);
                URI startUrl = URI.create(args[1]);
                CrawlOptions options = parseCrawlOptions(args);
                SiteCrawler crawler = context.getBean(SiteCrawler.class);
                Duration delay =
                        options.delay() == null ? SiteCrawler.DEFAULT_DELAY : options.delay();
                int maxDiscovered =
                        options.maxDiscovered() == null
                                ? SiteCrawler.DEFAULT_DISCOVERY_LIMIT
                                : options.maxDiscovered();
                int maxPending =
                        options.maxPending() == null
                                ? SiteCrawler.DEFAULT_QUEUE_LIMIT
                                : options.maxPending();
                Instant startedAt = Instant.now();
                var result = crawler.crawl(startUrl, maxPages, delay, maxDiscovered, maxPending);
                Instant finishedAt = Instant.now();
                var audit = context.getBean(SeoAuditEngine.class).audit(result);
                var hreflangFindings = findingsOfType(audit, HreflangReciprocity.Finding.class);
                var brokenLinks = findingsOfType(audit, BrokenLinks.Finding.class);
                var invalidHreflang =
                        findingsOfType(audit, HreflangReciprocity.InvalidDeclaration.class);
                printCrawl(result, hreflangFindings, brokenLinks, invalidHreflang, audit);
                if (options.jsonPath() != null) {
                    var configuration =
                            new AuditJson.Configuration(
                                    maxPages, maxDiscovered, maxPending, delay.toMillis());
                    var metadata =
                            new AuditJson.CrawlMetadata(startedAt, finishedAt, configuration);
                    AuditJson.write(options.jsonPath(), startUrl, result, audit, metadata);
                    System.out.println("JSON written to " + options.jsonPath());
                }
                if (result.robotsError() != null) {
                    throw new IOException("Could not load the robots policy.");
                }
                if (options.csvPath() != null) {
                    HreflangCsv.write(options.csvPath(), hreflangFindings);
                    System.out.println("CSV written to " + options.csvPath());
                }
                if (options.brokenLinksCsvPath() != null) {
                    BrokenLinksCsv.write(options.brokenLinksCsvPath(), brokenLinks);
                    System.out.println(
                            "Broken links CSV written to " + options.brokenLinksCsvPath());
                }
                if (options.invalidHreflangCsvPath() != null) {
                    InvalidHreflangCsv.write(options.invalidHreflangCsvPath(), invalidHreflang);
                    System.out.println(
                            "Invalid hreflang CSV written to " + options.invalidHreflangCsvPath());
                }
            } else {
                printInspection(context.getBean(PageInspector.class).inspect(URI.create(args[0])));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("CrawlSight interrupted.");
            System.exit(1);
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("CrawlSight failed: " + exception.getMessage());
            System.exit(1);
        }
    }

    private static int startViewer(String[] args) {
        if (args.length > 2) {
            System.err.println("Usage: java -jar " + Release.JAR + " view [port]");
            return 2;
        }
        try {
            int port = args.length == 2 ? Integer.parseInt(args[1]) : 8765;
            var viewer = ReportViewer.start(port);
            System.out.println("CrawlSight report viewer: " + viewer.address());
            System.out.println("Press Ctrl+C to stop.");
            return 0;
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("Could not start the report viewer: " + exception.getMessage());
            return 1;
        }
    }

    private static int compareReports(String[] args) {
        boolean export = args.length == 5 && args[3].equals("--json") && !args[4].isBlank();
        if (args.length != 3 && !export) {
            System.err.println(
                    "Usage: java -jar "
                            + Release.JAR
                            + " compare <before.json> <after.json> [--json <path>]");
            return 2;
        }
        try {
            Path before = Path.of(args[1]);
            Path after = Path.of(args[2]);
            var engine = CrawlComparison.standard();
            CrawlComparison.Result comparison;
            if (export) {
                var report = engine.compareWithEvidence(before, after);
                ComparisonJson.write(Path.of(args[4]), report);
                comparison = report.result();
            } else {
                comparison = engine.compare(before, after);
            }
            if (comparison.originMismatch() != null) {
                var mismatch = comparison.originMismatch();
                System.err.printf(
                        "Warning: reports start on different origins. Before: %s After: %s%n",
                        mismatch.before(), mismatch.after());
            }
            for (var status : CrawlComparison.Status.values()) {
                var matching =
                        comparison.changes().stream()
                                .filter(change -> change.status() == status)
                                .toList();
                System.out.println(status.label() + ": " + matching.size());
                for (var change : matching) {
                    var key = change.key();
                    String target = key.target().isEmpty() ? "" : " -> " + key.target();
                    String qualifier =
                            key.qualifier().isEmpty() ? "" : " [" + key.qualifier() + "]";
                    System.out.printf(
                            "  %s%s %s%s (%s)%n",
                            key.rule(), qualifier, key.source(), target, change.message());
                }
            }
            return 0;
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("CrawlSight comparison failed: " + exception.getMessage());
            return 1;
        }
    }

    private static CrawlOptions parseCrawlOptions(String[] args) {
        Duration delay = null;
        Integer maxDiscovered = null;
        Integer maxPending = null;
        Path csvPath = null;
        Path brokenLinksCsvPath = null;
        Path jsonPath = null;
        Path invalidHreflangCsvPath = null;
        for (int i = 3; i < args.length; i += 2) {
            String option = args[i];
            String value = args[i + 1];
            switch (option) {
                case "--delay-ms" -> {
                    if (delay != null) {
                        throw new IllegalArgumentException(
                                "--delay-ms can only be specified once.");
                    }
                    delay = parseDelay(value);
                }
                case "--max-discovered" ->
                        maxDiscovered = parseCrawlBound(option, value, maxDiscovered);
                case "--max-pending" -> maxPending = parseCrawlBound(option, value, maxPending);
                case "--csv" -> csvPath = parseOutputPath(option, value, csvPath);
                case "--broken-links-csv" ->
                        brokenLinksCsvPath = parseOutputPath(option, value, brokenLinksCsvPath);
                case "--invalid-hreflang-csv" ->
                        invalidHreflangCsvPath =
                                parseOutputPath(option, value, invalidHreflangCsvPath);
                case "--json" -> jsonPath = parseOutputPath(option, value, jsonPath);
                default -> throw new IllegalArgumentException("Unknown crawl option: " + option);
            }
        }
        Set<Path> destinations = new HashSet<>();
        for (Path path :
                new Path[] {csvPath, brokenLinksCsvPath, jsonPath, invalidHreflangCsvPath}) {
            if (path != null && !destinations.add(path.toAbsolutePath().normalize())) {
                throw new IllegalArgumentException("Reports need different output paths.");
            }
        }
        return new CrawlOptions(
                delay,
                maxDiscovered,
                maxPending,
                csvPath,
                brokenLinksCsvPath,
                jsonPath,
                invalidHreflangCsvPath);
    }

    private static Path parseOutputPath(String option, String value, Path previous) {
        if (previous != null || value.isBlank() || value.startsWith("--")) {
            throw new IllegalArgumentException(option + " requires one output path.");
        }
        return Path.of(value);
    }

    private static int parseCrawlBound(String option, String value, Integer previous) {
        if (previous != null) {
            throw new IllegalArgumentException(option + " can only be specified once.");
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(option + " requires a positive integer.");
        }
    }

    private record CrawlOptions(
            Duration delay,
            Integer maxDiscovered,
            Integer maxPending,
            Path csvPath,
            Path brokenLinksCsvPath,
            Path jsonPath,
            Path invalidHreflangCsvPath) {}

    private static int parseLimit(String argument) {
        try {
            return Integer.parseInt(argument);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("The page limit must be a positive integer.");
        }
    }

    private static Duration parseDelay(String argument) {
        try {
            return Duration.ofMillis(Integer.parseInt(argument));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "The request delay must be a positive integer in milliseconds.");
        }
    }

    private static void printCrawl(
            SiteCrawler.CrawlResult result,
            List<HreflangReciprocity.Finding> findings,
            List<BrokenLinks.Finding> brokenLinks,
            List<HreflangReciprocity.InvalidDeclaration> invalidHreflang,
            List<SeoFinding> audit) {
        int fetchErrors = 0;
        for (SiteCrawler.CrawlEntry entry : result.entries()) {
            if (entry.page() == null) {
                fetchErrors++;
                System.out.println("ERROR " + entry.url() + " (" + entry.fetchError() + ")");
            } else {
                System.out.println(entry.page().statusCode() + " " + entry.url());
                printSeoEvidence(entry.page());
            }
        }
        System.out.println("URLs attempted: " + result.entries().size());
        System.out.println("Fetch errors: " + fetchErrors);
        if (result.robotsError() != null) {
            System.out.println(
                    "Robots policy unavailable (" + result.robotsError() + "). Crawl blocked.");
        }
        System.out.println("URLs skipped by robots policy: " + result.robotsSkipped().size());
        result.robotsSkipped().forEach(url -> System.out.println("  " + url));
        System.out.println("Unique URLs discovered: " + result.discoveredUrls());
        if (result.discoveryTruncated()) {
            System.out.println("Discovery truncated by the unique URL limit.");
        }
        if (result.queueTruncated()) {
            System.out.println("Discovery truncated by the pending queue limit.");
        }
        System.out.println("Discovered URLs left unvisited: " + result.remainingUrls());
        System.out.println("Broken internal links: " + brokenLinks.size());
        for (var finding : brokenLinks) {
            System.out.printf(
                    "  %d %s -> %s%n", finding.statusCode(), finding.source(), finding.target());
        }
        System.out.println("Hreflang reciprocity findings: " + findings.size());
        for (var finding : findings) {
            System.out.printf(
                    "  %s [%s] %s -> %s%n",
                    finding.outcome().label(),
                    finding.language(),
                    finding.source(),
                    finding.target());
        }
        System.out.println("Invalid hreflang declarations: " + invalidHreflang.size());
        for (var finding : invalidHreflang) {
            printInvalidHreflang(finding.source() + " ", finding.declaration());
        }
        var additionalFindings =
                audit.stream()
                        .filter(
                                finding ->
                                        !(finding instanceof BrokenLinks.Finding
                                                || finding instanceof HreflangReciprocity.Finding
                                                || finding
                                                        instanceof
                                                        HreflangReciprocity.InvalidDeclaration))
                        .toList();
        if (!additionalFindings.isEmpty()) {
            System.out.println("Additional SEO findings: " + additionalFindings.size());
            for (var finding : additionalFindings) {
                System.out.printf("  %s: %s%n", finding.message(), finding.source());
            }
        }
    }

    private static <T extends SeoFinding> List<T> findingsOfType(
            List<SeoFinding> findings, Class<T> type) {
        return findings.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static void printSeoEvidence(PageInspection page) {
        if (page.redirectLocation() != null) {
            System.out.println("  Redirect Location: " + formatUrl(page.redirectLocation()));
        }
        page.metaRobots().forEach(value -> System.out.println("  Meta robots: " + value));
        page.xRobotsTags().forEach(value -> System.out.println("  X-Robots-Tag: " + value));
        page.canonicalDeclarations()
                .forEach(
                        value ->
                                System.out.println("  Canonical declaration: " + formatUrl(value)));
    }

    private static String formatUrl(PageInspection.UrlDeclaration declaration) {
        if (declaration.resolvedUrl() == null
                || declaration.rawValue().equals(declaration.resolvedUrl().toString())) {
            return declaration.rawValue();
        }
        return declaration.rawValue() + " -> " + declaration.resolvedUrl();
    }

    private static void printInvalidHreflang(
            String source, PageInspection.InvalidHreflang declaration) {
        System.out.printf(
                "  %s[%s] %s (%s)%n",
                source, declaration.language(), declaration.href(), declaration.reason());
    }

    private static void printInspection(PageInspection page) {
        System.out.println("HTTP status: " + page.statusCode());
        System.out.println("Title: " + page.title());
        System.out.println("Meta description: " + page.metaDescription());
        System.out.println("Canonical URL: " + page.canonicalUrl());
        printSeoEvidence(page);
        page.invalidHreflang().forEach(declaration -> printInvalidHreflang("", declaration));
        System.out.println("Headings:");
        page.headings()
                .forEach(
                        heading -> System.out.println("  " + heading.tag() + " " + heading.text()));
        System.out.println("Internal links:");
        page.internalLinks().forEach(link -> System.out.println("  " + link));
    }
}
