package com.crawlsight.inspection;

import com.crawlsight.Cancellation;
import com.crawlsight.model.PageInspection.Anchor;
import com.crawlsight.model.PageInspection.InternalLink;
import com.crawlsight.model.PageInspection.LinkObservations;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class InternalLinks {
    private static final int MAX_TARGETS = 128;
    private static final int MAX_ANCHORS = 2;

    private InternalLinks() {}

    static String destination(Element element, URI source) {
        String href = element.attr("href").strip();
        if (href.isEmpty() || href.startsWith("#")) return null;
        URI resolved = HtmlPageParser.resolveLink(element);
        if (resolved == null) return null;
        String absolute = HtmlPageParser.withoutFragment(resolved.toString());
        if (!HtmlPageParser.sameOrigin(absolute, source)) return null;
        // Cloudflare replaces mailto links with a decoder endpoint plus an encoded fragment.
        String path = URI.create(absolute).getRawPath();
        if ("/cdn-cgi/l/email-protection".equals(path)
                || "/cdn-cgi/l/email-protection/".equals(path)) return null;
        return absolute;
    }

    static LinkObservations observe(Document document, URI source) {
        var links = new LinkedHashMap<URI, Occurrences>();
        boolean truncated = false;
        for (var element : document.select("a[href]")) {
            Cancellation.check();
            String absolute = destination(element, source);
            if (absolute == null) continue;
            URI target = URI.create(absolute);
            var counts = links.get(target);
            if (counts == null) {
                if (links.size() == MAX_TARGETS || absolute.length() > 1024) {
                    truncated = true;
                    continue;
                }
                counts = new Occurrences();
                links.put(target, counts);
            }
            String text = element.text();
            String name = accessibleName(document, element, text);
            counts.total++;
            if (name.isBlank()) counts.empty++;
            if (counts.anchors.size() < MAX_ANCHORS) {
                var anchor = new Anchor(sample(text), sample(name));
                if (!counts.anchors.contains(anchor)) counts.anchors.add(anchor);
            }
        }
        return new LinkObservations(
                links.entrySet().stream()
                        .map(
                                e ->
                                        new InternalLink(
                                                e.getKey(),
                                                e.getValue().total,
                                                e.getValue().empty,
                                                List.copyOf(e.getValue().anchors)))
                        .toList(),
                truncated);
    }

    private static String accessibleName(Document document, Element link, String text) {
        for (String id : link.attr("aria-labelledby").strip().split("\\s+")) {
            Cancellation.check();
            if (id.isEmpty()) continue;
            var label = document.getElementById(id);
            if (label != null && !label.text().isBlank()) return label.text();
        }
        if (!link.attr("aria-label").isBlank()) return link.attr("aria-label");
        if (!text.isBlank()) return text;
        for (var image : link.select("img[alt]")) {
            if (!image.attr("alt").isBlank()) return image.attr("alt");
        }
        return link.attr("title");
    }

    private static String sample(String text) {
        return text.substring(
                0, text.offsetByCodePoints(0, Math.min(80, text.codePointCount(0, text.length()))));
    }

    private static final class Occurrences {
        private int total;
        private int empty;
        private final List<Anchor> anchors = new ArrayList<>(MAX_ANCHORS);
    }
}
