package com.crawlsight.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.crawlsight.crawler.SiteCrawler.CrawlEntry;
import com.crawlsight.crawler.SiteCrawler.CrawlResult;
import com.crawlsight.inspection.HtmlPageParser;
import com.crawlsight.model.SeoFinding;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

class MissingPageTitleTest {
    private final HtmlPageParser parser = new HtmlPageParser();

    @Test
    void reportsAbsentEmptyAndWhitespaceOnlyTitles() throws Exception {
        var absent = html("/absent", 200, "");
        var empty = html("/empty", 200, "<title></title>");
        var blank = html("/blank", 200, "<title> \n\t </title>");

        var findings = new MissingPageTitle().evaluate(List.of(absent, empty, blank));

        assertEquals(
                List.of(
                        new MissingPageTitle.Finding(absent.url()),
                        new MissingPageTitle.Finding(empty.url()),
                        new MissingPageTitle.Finding(blank.url())),
                findings);
        assertEquals(
                new SeoFinding.Key("MISSING_PAGE_TITLE", absent.url(), "", ""),
                findings.getFirst().key());
    }

    @Test
    void registeredRuleIgnoresFailedFetchesErrorsPdfsAndNonemptyTitles() throws Exception {
        var absent = html("/absent", 200, "");
        var error = html("/error", 503, "");
        var firstTitle = html("/first", 200, "<title>A</title>");
        var secondTitle = html("/second", 200, "<title>B</title>");
        URI pdfUrl = URI.create("https://example.test/document.pdf");
        var pdf =
                parser.parse(
                        pdfUrl, 200, "application/pdf", "%PDF".getBytes(StandardCharsets.UTF_8));

        var crawl =
                new CrawlResult(
                        List.of(
                                entry(absent),
                                entry(error),
                                entry(firstTitle),
                                entry(secondTitle),
                                new CrawlEntry(pdfUrl, pdf, null),
                                new CrawlEntry(
                                        URI.create("https://example.test/failed"),
                                        null,
                                        "Connection failed")),
                        0,
                        List.of(),
                        null);

        try (var context = new AnnotationConfigApplicationContext("com.crawlsight.analysis")) {
            assertEquals(
                    List.of(new MissingPageTitle.Finding(absent.url())),
                    context.getBean(SeoAuditEngine.class).audit(crawl).stream()
                            .filter(MissingPageTitle.Finding.class::isInstance)
                            .toList());
        }
    }

    private AuditPage html(String path, int status, String head) throws IOException {
        URI url = URI.create("https://example.test" + path);
        byte[] body =
                ("<html><head>" + head + "</head><body>Page</body></html>")
                        .getBytes(StandardCharsets.UTF_8);
        return new AuditPage(url, parser.parse(url, status, "text/html", body));
    }

    private static CrawlEntry entry(AuditPage page) {
        return new CrawlEntry(page.url(), page.inspection(), null);
    }
}
