package com.crawlsight.analysis;

import com.crawlsight.Cancellation;
import com.crawlsight.crawler.CrawlUrls;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

final class DuplicateText {
    private DuplicateText() {}

    static <T> List<T> groups(
            List<AuditPage> pages, Function<AuditPage, String> valueOf, GroupFactory<T> factory) {
        var groups = new TreeMap<URI, Map<String, TreeSet<URI>>>();
        for (AuditPage page : pages) {
            Cancellation.check();
            String value = valueOf.apply(page);
            if (page.successfulHtml() && !value.isBlank()) {
                URI url = CrawlUrls.normalize(page.url());
                groups.computeIfAbsent(url.resolve("/"), origin -> new TreeMap<>())
                        .computeIfAbsent(value, text -> new TreeSet<>())
                        .add(url);
            }
        }
        return groups.entrySet().stream()
                .flatMap(
                        group ->
                                group.getValue().entrySet().stream()
                                        .peek(entry -> Cancellation.check())
                                        .filter(entry -> entry.getValue().size() > 1)
                                        .map(
                                                entry ->
                                                        factory.create(
                                                                group.getKey(),
                                                                entry.getKey(),
                                                                List.copyOf(entry.getValue()))))
                .toList();
    }

    @FunctionalInterface
    interface GroupFactory<T> {
        T create(URI origin, String value, List<URI> urls);
    }
}
