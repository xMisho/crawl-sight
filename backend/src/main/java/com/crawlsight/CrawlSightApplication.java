package com.crawlsight;

import org.springframework.boot.Banner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

@SpringBootApplication
public class CrawlSightApplication {
    public static void main(String[] args) {
        boolean crawl = args.length > 0 && args[0].equals("crawl");
        if (crawl ? args.length < 3 || args.length % 2 == 0 : args.length != 1) {
            System.err.println("Usage: java -jar crawl-sight-0.1.0-SNAPSHOT.jar <url>");
            System.err.println("   or: java -jar crawl-sight-0.1.0-SNAPSHOT.jar crawl <url> <max-pages> [--delay-ms <milliseconds>] [--csv <path>] [--broken-links-csv <path>]");
            System.exit(2);
        }

        try (var context = new SpringApplicationBuilder(CrawlSightApplication.class)
                .bannerMode(Banner.Mode.OFF)
                .properties("logging.level.root=ERROR")
                .run()) {
            if (crawl) {
                int maxPages = parseLimit(args[2]);
                URI startUrl = URI.create(args[1]);
                CrawlOptions options = parseCrawlOptions(args);
                SiteCrawler crawler = context.getBean(SiteCrawler.class);
                var result = options.delay() == null ? crawler.crawl(startUrl, maxPages)
                        : crawler.crawl(startUrl, maxPages, options.delay());
                var findings = new HreflangReciprocity().analyze(result);
                var brokenLinks = BrokenLinks.analyze(result);
                printCrawl(result, findings, brokenLinks);
                if (result.robotsError() != null) {
                    throw new IOException("Could not load the robots policy.");
                }
                if (options.csvPath() != null) {
                    HreflangCsv.write(options.csvPath(), findings);
                    System.out.println("CSV written to " + options.csvPath());
                }
                if (options.brokenLinksCsvPath() != null) {
                    BrokenLinksCsv.write(options.brokenLinksCsvPath(), brokenLinks);
                    System.out.println("Broken links CSV written to " + options.brokenLinksCsvPath());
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

    private static CrawlOptions parseCrawlOptions(String[] args) {
        Duration delay = null;
        Path csvPath = null;
        Path brokenLinksCsvPath = null;
        for (int i = 3; i < args.length; i += 2) {
            String option = args[i];
            String value = args[i + 1];
            switch (option) {
                case "--delay-ms" -> {
                    if (delay != null) {
                        throw new IllegalArgumentException("--delay-ms can only be specified once.");
                    }
                    delay = parseDelay(value);
                }
                case "--csv" -> csvPath = parseOutputPath(option, value, csvPath);
                case "--broken-links-csv" -> brokenLinksCsvPath = parseOutputPath(option, value, brokenLinksCsvPath);
                default -> throw new IllegalArgumentException("Unknown crawl option: " + option);
            }
        }
        if (csvPath != null && brokenLinksCsvPath != null
                && csvPath.toAbsolutePath().normalize().equals(brokenLinksCsvPath.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("The two CSV reports need different output paths.");
        }
        return new CrawlOptions(delay, csvPath, brokenLinksCsvPath);
    }

    private static Path parseOutputPath(String option, String value, Path previous) {
        if (previous != null || value.isBlank() || value.startsWith("--")) {
            throw new IllegalArgumentException(option + " requires one output path.");
        }
        return Path.of(value);
    }

    private record CrawlOptions(Duration delay, Path csvPath, Path brokenLinksCsvPath) {}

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
            throw new IllegalArgumentException("The request delay must be a positive integer in milliseconds.");
        }
    }

    private static void printCrawl(SiteCrawler.CrawlResult result, List<HreflangReciprocity.Finding> findings,
                                   List<BrokenLinks.Finding> brokenLinks) {
        int fetchErrors = 0;
        for (SiteCrawler.CrawlEntry entry : result.entries()) {
            if (entry.page() == null) {
                fetchErrors++;
                System.out.println("ERROR " + entry.url() + " (" + entry.fetchError() + ")");
            } else {
                System.out.println(entry.page().statusCode() + " " + entry.url());
            }
        }
        System.out.println("URLs attempted: " + result.entries().size());
        System.out.println("Fetch errors: " + fetchErrors);
        if (result.robotsError() != null) {
            System.out.println("Robots policy unavailable (" + result.robotsError() + "). Crawl blocked.");
        }
        System.out.println("URLs skipped by robots policy: " + result.robotsSkipped().size());
        result.robotsSkipped().forEach(url -> System.out.println("  " + url));
        System.out.println("Discovered URLs left unvisited: " + result.remainingUrls());
        System.out.println("Broken internal links: " + brokenLinks.size());
        for (var finding : brokenLinks) {
            System.out.printf("  %d %s -> %s%n", finding.statusCode(), finding.source(), finding.target());
        }
        System.out.println("Hreflang reciprocity findings: " + findings.size());
        for (var finding : findings) {
            System.out.printf("  %s [%s] %s -> %s%n",
                    finding.outcome().label(), finding.language(), finding.source(), finding.target());
        }
    }

    private static void printInspection(PageInspection page) {
        System.out.println("HTTP status: " + page.statusCode());
        System.out.println("Title: " + page.title());
        System.out.println("Meta description: " + page.metaDescription());
        System.out.println("Canonical URL: " + page.canonicalUrl());
        System.out.println("Headings:");
        page.headings().forEach(heading -> System.out.println("  " + heading.tag() + " " + heading.text()));
        System.out.println("Internal links:");
        page.internalLinks().forEach(link -> System.out.println("  " + link));
    }
}
