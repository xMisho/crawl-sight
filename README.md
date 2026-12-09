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

Run this from the repository root after building the JAR. Start with a local test site.

```sh
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar crawl http://localhost:8000/ 20 --delay-ms 1000
```

The crawler follows same-origin links from successful HTML responses in breadth-first order.
It removes fragments, normalizes dot segments and default ports, and preserves query strings.
Each URL attempt counts toward the limit, including HTTP errors and network failures.
The summary lists each attempted URL and how many discovered URLs remain unvisited.
Redirect destinations are not followed.

Each crawl fetches the starting origin’s `/robots.txt` once and applies the
rules for `CrawlSight`. A 404 or 410 allows crawling. Other unexpected statuses,
including redirects, and connection failures stop the crawl with exit code 1. Robots skips are
reported separately and do not count toward the page limit.

Crawl mode waits after each response or failed attempt before making another
request, including after the robots.txt fetch. The default is 1,000 milliseconds.
Override it with `--delay-ms` and a positive integer. This delay is per crawl,
which visits a single origin. Single-page inspection still makes one request.

HTTP response bodies are limited to 2 MiB for pages and 512 KiB for
`robots.txt`. An oversized page counts as a fetch error. An oversized robots
response blocks the crawl.

### Broken internal links

The terminal report lists the source URL, target URL, and status for each
internal link whose target returned HTTP 404 or 410. If two pages point to
the same broken URL, the crawler fetches it once and reports both sources.
The report uses confirmed HTTP responses from this crawl.

### Hreflang reciprocity

The crawl report checks HTML `link rel="alternate"` declarations with a
`hreflang` attribute. A **missing return link** means the crawler fetched the
target as successful HTML and found no hreflang link back to the source URL.
**Target not verified** means the crawler had no successful HTML inspection
for that target. This includes pages beyond the crawl limit, other origins,
redirects, and failed requests. Link the language pages with ordinary navigation
links so the crawler can discover them within its existing crawl scope.

Try the [local three-language demo](docs/hreflang-demo.md) to reproduce a missing
return link and verify the fix.

### CSV export

Add `--csv <path>` to export the hreflang findings as a UTF-8 CSV with the
columns `outcome`, `language`, `source_url`, and `target_url`.

```sh
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar crawl http://127.0.0.1:8000/en.html 10 --csv findings.csv
```

The terminal still shows the crawl summary. With zero findings the CSV contains
only the header. Use a new filename for each run. If robots.txt could not be
retrieved and blocked the crawl, the command exits with an error without creating
the report. Language values that look like spreadsheet formulas receive a leading
apostrophe in the CSV.

Add `--broken-links-csv <path>` for a separate report with the columns
`source_url`, `target_url`, and `status_code`. Use either export flag on its
own, or both with different filenames. Each source page gets its own row for
a confirmed broken target. With zero broken links, the report contains only
the header.

## Automated builds

GitHub Actions builds the backend and runs the Maven test suite on Java 21
for pushes to `main` and pull requests targeting `main`.
