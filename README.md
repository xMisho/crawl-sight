# crawl-sight
An extensible Java-based website crawler and technical SEO auditing platform designed to identify, analyze and report on-site SEO issues.

## Single-page inspection

With Java 21 or newer and Maven installed, run these commands from the repository root.
Use a page on your own site or a local test server.

```sh
mvn -f backend/pom.xml clean package
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar http://localhost:8000/
```

CrawlSight reports the HTTP status and extracts the title, meta description, headings,
canonical URL, and unique same-origin links from HTML responses. It reads the response
HTML before JavaScript runs, reports redirect statuses directly, and inspects one URL per run.

## Bounded site crawl

Run this against a local test site from the repository root after building the JAR.

```sh
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar crawl http://localhost:8000/ 20
```

The crawler follows same-origin links from successful HTML responses in breadth-first order.
It removes fragments, normalizes dot segments and default ports, and preserves query strings.
Each URL attempt counts toward the limit, including HTTP errors and network failures.
The summary lists each attempted URL and how many discovered URLs remain unvisited.
Redirect destinations are not followed. Use local sites for now while robots.txt handling
and rate limiting are pending.

### Hreflang reciprocity

The crawl report checks HTML `link rel="alternate"` declarations with a
`hreflang` attribute. A **missing return link** means the crawler fetched the
target as successful HTML and found no hreflang link back to the source URL.
**Target not verified** means the crawler had no successful HTML inspection
for that target. This includes pages beyond the crawl limit, other origins,
redirects, and failed requests. Link the language pages with ordinary navigation
links so the crawler can discover them within its existing crawl scope.
