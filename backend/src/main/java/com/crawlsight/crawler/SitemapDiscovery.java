package com.crawlsight.crawler;

import com.crawlsight.http.HttpFetcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

public final class SitemapDiscovery {
    static final int MAX_DOCUMENTS = 16;
    static final int MAX_NESTING = 4;
    static final int MAX_ENTRIES = 2000;
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String PROTOCOL = "http://www.sitemaps.org/schemas/sitemap/0.9";

    private SitemapDiscovery() {}

    public record Options(Boolean enabled, List<String> urls) {
        public static final Options DEFAULT = new Options(false, List.of());

        public Options {
            enabled = Boolean.TRUE.equals(enabled);
            if (urls == null) urls = List.of();
            if (urls.size() > 8 || urls.stream().anyMatch(url -> absolute(url) == null)) {
                throw new IllegalArgumentException(
                        "Provide up to eight absolute HTTP(S) sitemap URLs without credentials.");
            }
            urls = List.copyOf(urls);
            if (!enabled && !urls.isEmpty())
                throw new IllegalArgumentException("Enable sitemaps to provide sitemap URLs.");
        }

        public void validateOrigin(URI seed) {
            URI origin = CrawlUrls.normalize(seed).resolve("/");
            if (urls.stream()
                    .map(SitemapDiscovery::absolute)
                    .anyMatch(url -> !url.resolve("/").equals(origin))) {
                throw new IllegalArgumentException(
                        "Sitemap URLs must share the approved crawl origin.");
            }
        }
    }

    public record Entry(
            URI sitemap, String originalUrl, String lastmod, URI url, String exclusion) {}

    public record Document(URI url, String source, URI parent, String state, String detail) {}

    public record Result(List<Document> documents, List<Entry> entries, boolean incomplete) {}

    private record Candidate(URI url, String source, List<URI> ancestors) {}

    private record Location(String url, String lastmod) {}

    private record Parsed(boolean index, List<Location> locations, boolean truncated) {}

    static Result discover(
            URI seed,
            CrawlScope.Rules rules,
            Options options,
            RobotsPolicy robots,
            HttpFetcher.RequestSession requests)
            throws InterruptedException {
        URI origin = seed.resolve("/");
        var pending = new ArrayDeque<Candidate>();
        var scheduled = new HashSet<URI>();
        var edges = new HashMap<URI, Set<URI>>();
        var documents = new ArrayList<Document>();
        var entries = new ArrayList<Entry>();
        boolean incomplete = robots.error() != null || robots.sitemapDeclarationsTruncated();
        for (String url : options.urls())
            incomplete |= !offer(pending, scheduled, documents, origin, url, "MANUAL", List.of());
        for (String url : robots.sitemaps())
            incomplete |= !offer(pending, scheduled, documents, origin, url, "ROBOTS", List.of());
        for (String path : List.of("/sitemap.xml", "/sitemap_index.xml", "/sitemap.xml.gz")) {
            incomplete |=
                    !offer(
                            pending,
                            scheduled,
                            documents,
                            origin,
                            origin.resolve(path).toString(),
                            "STANDARD",
                            List.of());
        }
        while (!pending.isEmpty()) {
            checkCancelled();
            var candidate = pending.remove();
            URI url = candidate.url();
            URI parent = candidate.ancestors().isEmpty() ? null : candidate.ancestors().getLast();
            if (!robots.allows(url)) {
                documents.add(
                        new Document(url, candidate.source(), parent, "ROBOTS_BLOCKED", null));
                incomplete = true;
                continue;
            }
            try {
                var response = requests.fetch(url, MAX_BYTES);
                int status = response.statusCode();
                if (status != 200) {
                    boolean absent =
                            candidate.source().equals("STANDARD")
                                    && (status == 404 || status == 410);
                    documents.add(
                            new Document(
                                    url,
                                    candidate.source(),
                                    parent,
                                    absent ? "ABSENT" : "ERROR",
                                    "HTTP " + status));
                    incomplete |= !absent;
                    continue;
                }
                var parsed = parse(response.body(), MAX_ENTRIES - entries.size());
                documents.add(
                        new Document(
                                url,
                                candidate.source(),
                                parent,
                                "PROCESSED",
                                parsed.truncated() ? "Sitemap entry limit reached." : null));
                incomplete |= parsed.truncated();
                if (parsed.index()) {
                    var ancestors = new ArrayList<>(candidate.ancestors());
                    ancestors.add(url);
                    for (var location : parsed.locations()) {
                        checkCancelled();
                        URI child = absolute(location.url());
                        if (child != null
                                && scheduled.contains(child)
                                && reaches(edges, child, url, new HashSet<>())) {
                            if (documents.size() < MAX_DOCUMENTS * 2) {
                                documents.add(new Document(child, "INDEX", url, "CYCLE", null));
                            }
                            incomplete = true;
                            continue;
                        }
                        incomplete |=
                                !offer(
                                        pending,
                                        scheduled,
                                        documents,
                                        origin,
                                        location.url(),
                                        "INDEX",
                                        List.copyOf(ancestors));
                        if (child != null && scheduled.contains(child)) {
                            edges.computeIfAbsent(url, ignored -> new HashSet<>()).add(child);
                        }
                    }
                } else {
                    for (var location : parsed.locations()) {
                        checkCancelled();
                        URI original = absolute(location.url());
                        URI target = original == null ? null : rules.normalize(original);
                        String exclusion = target == null ? "INVALID" : rules.rejection(target, 0);
                        entries.add(
                                new Entry(
                                        url,
                                        location.url(),
                                        location.lastmod(),
                                        target,
                                        exclusion));
                    }
                }
            } catch (XMLStreamException | IOException exception) {
                documents.add(
                        new Document(
                                url,
                                candidate.source(),
                                parent,
                                "ERROR",
                                exception instanceof XMLStreamException
                                        ? "Malformed or unsupported sitemap XML."
                                        : "Sitemap fetch or decompression failed."));
                incomplete = true;
            }
        }
        return new Result(List.copyOf(documents), List.copyOf(entries), incomplete);
    }

    private static boolean reaches(
            Map<URI, Set<URI>> edges, URI from, URI target, Set<URI> visited) {
        if (from.equals(target)) return true;
        return visited.add(from)
                && edges.getOrDefault(from, Set.of()).stream()
                        .anyMatch(next -> reaches(edges, next, target, visited));
    }

    private static boolean offer(
            ArrayDeque<Candidate> pending,
            HashSet<URI> scheduled,
            List<Document> documents,
            URI origin,
            String value,
            String source,
            List<URI> ancestors) {
        URI url = absolute(value);
        URI parent = ancestors.isEmpty() ? null : ancestors.getLast();
        String rejection =
                url == null
                        ? "INVALID"
                        : !origin.equals(url.resolve("/"))
                                ? "CROSS_ORIGIN"
                                : ancestors.contains(url)
                                        ? "CYCLE"
                                        : ancestors.size() > MAX_NESTING ? "NESTING_LIMIT" : null;
        if (rejection == null && scheduled.contains(url)) return true;
        if (rejection == null && scheduled.size() == MAX_DOCUMENTS) rejection = "DOCUMENT_LIMIT";
        if (rejection != null) {
            if (documents.size() < MAX_DOCUMENTS * 2)
                documents.add(new Document(url, source, parent, rejection, null));
            return false;
        }
        scheduled.add(url);
        pending.add(new Candidate(url, source, ancestors));
        return true;
    }

    private static URI absolute(String value) {
        if (value == null || value.isBlank() || value.length() > 4096) return null;
        try {
            URI uri = URI.create(value);
            return CrawlUrls.isHttpUrlWithoutCredentials(uri) && uri.getRawFragment() == null
                    ? CrawlUrls.normalize(uri)
                    : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Parsed parse(byte[] payload, int remaining)
            throws IOException, XMLStreamException, InterruptedException {
        if (payload.length >= 2 && (payload[0] & 255) == 0x1f && (payload[1] & 255) == 0x8b) {
            try (var gzip = new GZIPInputStream(new ByteArrayInputStream(payload))) {
                payload = gzip.readNBytes(MAX_BYTES + 1);
                if (payload.length > MAX_BYTES)
                    throw new IOException("Sitemap exceeds expanded size limit.");
            }
        }
        checkCancelled();
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setXMLResolver(
                (publicId, systemId, base, namespace) -> {
                    throw new XMLStreamException("External XML disabled.");
                });
        var reader = factory.createXMLStreamReader(new ByteArrayInputStream(payload));
        var locations = new ArrayList<Location>();
        boolean index = false;
        boolean root = false;
        boolean entry = false;
        boolean truncated = false;
        int depth = 0;
        String field = null;
        String location = null;
        String lastmod = null;
        var value = new StringBuilder();
        try {
            while (reader.hasNext()) {
                checkCancelled();
                int event = reader.next();
                if (event == XMLStreamConstants.DTD
                        || event == XMLStreamConstants.ENTITY_REFERENCE) {
                    throw new XMLStreamException("DTD and entities are unsupported.");
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    if (depth > 32) throw new XMLStreamException("XML nesting limit reached.");
                    String name = reader.getLocalName();
                    String namespace = reader.getNamespaceURI();
                    boolean sitemapNamespace =
                            namespace == null || namespace.isEmpty() || PROTOCOL.equals(namespace);
                    if (depth == 1) {
                        root =
                                sitemapNamespace
                                        && (name.equals("urlset") || name.equals("sitemapindex"));
                        if (!root) throw new XMLStreamException("Expected sitemap XML root.");
                        index = name.equals("sitemapindex");
                    } else if (depth == 2) {
                        entry = sitemapNamespace && name.equals(index ? "sitemap" : "url");
                        location = null;
                        lastmod = null;
                    } else if (entry
                            && depth == 3
                            && sitemapNamespace
                            && (name.equals("loc") || name.equals("lastmod"))) {
                        field = name;
                        value.setLength(0);
                    } else if (field != null) {
                        throw new XMLStreamException("Unexpected nested sitemap field.");
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    if (depth == 3 && field != null) {
                        if (field.equals("loc")) location = value.toString().strip();
                        else lastmod = value.toString().strip();
                        field = null;
                    } else if (depth == 2 && entry) {
                        if (locations.size() < (index ? MAX_DOCUMENTS * 2 : remaining)) {
                            locations.add(new Location(location, lastmod));
                        } else {
                            truncated = true;
                        }
                    }
                    depth--;
                } else if (field != null
                        && (event == XMLStreamConstants.CHARACTERS
                                || event == XMLStreamConstants.CDATA)) {
                    int available = 4097 - value.length();
                    if (available > 0)
                        value.append(
                                reader.getTextCharacters(),
                                reader.getTextStart(),
                                Math.min(available, reader.getTextLength()));
                }
            }
        } finally {
            reader.close();
        }
        if (!root) throw new XMLStreamException("Missing sitemap XML root.");
        return new Parsed(index, List.copyOf(locations), truncated);
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
    }
}
