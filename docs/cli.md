# CLI and audit evidence

Run these commands from the repository root.

## Single-page inspection

With Java 21 or newer, Maven, and Node.js 24 installed, run these commands from the repository root.
Use a page on your own site or a local test server.

```sh
mvn -f backend/pom.xml clean package
java -jar backend/target/crawl-sight-0.9.0.jar http://localhost:8000/
```

CrawlSight reports the HTTP status and extracts the title, meta description, headings,
canonical URL, and unique same-origin links from HTML responses. It reads the response
HTML before JavaScript runs, reports redirect statuses directly, and inspects one URL per run.

## Bounded site crawl

Run this from the repository root after building the JAR. Start with a local test site.

```sh
java -jar backend/target/crawl-sight-0.9.0.jar crawl http://localhost:8000/ 20 --delay-ms 1000
```

The crawler follows same-origin links from successful HTML responses in breadth-first order.
It removes fragments, normalizes dot segments and default ports, and preserves query strings.
A Unicode path such as `/café` shares its crawl identity with `/caf%C3%A9`.
Repeated slashes, trailing slashes and encoded separators remain distinct.
For example, `/a/b`, `/a//b`, `/a/b/` and `/a%2Fb` can return different responses.
A query-only redirect such as `?lang=fr` replaces the query on the current path.
Each URL attempt counts toward the limit, including HTTP errors and network failures.
The summary lists each attempted URL and how many admitted URLs remain unvisited.
Redirect responses show their `Location` value and resolved destination when available.
This CLI command reports page redirects without following them.

The page limit counts fetch attempts. Two independent limits bound discovery:
`--max-discovered` caps the total unique URLs admitted, including the starting
URL (default 10,000), and `--max-pending` caps the number waiting in the queue
(default 2,000). The report names each limit that truncated discovery. A URL
omitted when the queue is full can be admitted if another page links to it
after space opens up.

Cloudflare email placeholders at the exact path `/cdn-cgi/l/email-protection`
(with or without a trailing slash) are excluded from link discovery and the
internal link graph. Other paths, including similarly named pages, remain eligible.

### Robots.txt handling

Before crawling, CrawlSight requests `/robots.txt` for the starting origin and
uses the **CrawlSight** user-agent group. This policy applies independently of
page redirect settings. Skipped pages do not consume the page budget.

| Response | CrawlSight behavior |
| --- | --- |
| 200 | Parse the policy and sitemap declarations. Reject HTML and oversized bodies. |
| 204, 404, 410 | Proceed without robots restrictions. |
| 301, 302, 303, 307, 308 | Follow up to five same-origin redirects with normal request pacing. |
| Other responses, including 401, 403, 429, partial responses and server errors | Stop and report the failed policy lookup. |

Network failures, missing or ambiguous redirect locations, loops, invalid
addresses, credentials and changes to scheme, host or effective port stop the
crawl. The API keeps every hop on the original approved addresses. This is
more restrictive than [RFC 9309](https://www.rfc-editor.org/rfc/rfc9309.html#section-2.3.1.2)
on cross-origin redirects and more conservative than
[Google's handling of most 4xx responses](https://developers.google.com/search/docs/crawling-indexing/robots/robots_txt).
CrawlSight does not retry as a different crawler. The CLI exits with code 1
when policy retrieval fails.

Crawl mode waits after each response or failed attempt before making another
request, including after the robots.txt fetch. The default is 1,000 milliseconds.
Override the crawl delay with `--delay-ms` and a positive integer. Site crawls,
robots.txt requests, and single-page inspections share an origin’s request
schedule within the application. Single-page inspections use the default delay.
Overlapping sessions honor the longest active delay, and an origin’s cooldown
survives the last session closing. Expired idle origins are removed when a new
session opens. Separate CLI processes have their own schedules.

### SEO evidence

The terminal shows every HTML canonical declaration, generic and Googlebot-specific
robots metadata, and all `X-Robots-Tag` response header values.
These signals are captured as evidence for later indexability analysis.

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
Missing or malformed hreflang language tags and unusable HTTP(S) targets are
reported separately with the original declaration. Language validation follows
[Google's documented code formats](https://developers.google.com/search/docs/specialty/international/localized-versions#supported-language-and-region-codes):
an assigned ISO 639-1 language, an optional assigned ISO 15924 script, an
optional assigned ISO 3166-1 alpha-2 region, or `x-default`. Codes are matched
case-insensitively. These checks validate declared codes and do not infer the
language or indexability of the target page.

Try the [local three-language demo](hreflang-demo.md) to reproduce a missing
return link and verify the fix.

### Missing page titles

Crawl mode reports successfully fetched HTML pages whose title is absent,
empty, or whitespace-only. This check is limited to title presence. Findings
appear in the terminal under **Additional SEO findings**.

### CSV export

Add `--csv <path>` to export the hreflang findings as a UTF-8 CSV with the
columns `outcome`, `language`, `source_url`, and `target_url`.

```sh
java -jar backend/target/crawl-sight-0.9.0.jar crawl http://127.0.0.1:8000/en.html 10 --csv findings.csv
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

### Invalid hreflang CSV

Add `--invalid-hreflang-csv invalid-hreflang.csv` to export the source URL,
declared language, raw target, and reason for each invalid declaration.
Use a new filename. A crawl without invalid declarations writes only the
header. Formula-like language and target values get a leading apostrophe
so spreadsheet apps can display them as text. The `--csv` report still
contains reciprocity findings.

### JSON audit report

Add `--json <path>` to write a versioned report with all audit findings
and crawl coverage.

```sh
java -jar backend/target/crawl-sight-0.9.0.jar crawl http://127.0.0.1:8000/en.html 10 --json audit.json
```

Version 1 contains `startUrl`, `coverage`, and `findings`. Reports also record
`startedAt` and `finishedAt` as UTC timestamps covering the crawl, including
robots.txt retrieval. The `configuration` object records the effective
`maxPages`, `maxDiscoveredUrls`, `maxPendingUrls`, and `delayMillis`, including
defaults. Each finding carries a
stable key (rule, source, target, and qualifier), a message, and any rule-specific
evidence. New findings also include a `severity` and `category`. Severity is an
audit priority. An unverified hreflang target is informational. Older reports
may omit both classification fields. Coverage lists admitted URLs as `FETCHED`, `FETCH_ERROR`,
`SKIPPED_ROBOTS`, or `UNVISITED`. HTTP error responses have state `FETCHED` and
their actual status code. HTML responses include the title, internal links, hreflang
declarations, and normalized canonical destinations used by the current rules. Discovery and queue truncation
flags indicate when the URL list is incomplete.

Use a new filename for each report. JSON can be exported alongside the CSVs.
When a robots.txt retrieval error blocks the crawl, JSON captures the error and
coverage, and the command exits with code 1. CSV exports require a crawl
that proceeds past robots.txt retrieval.

On-page checks evaluate successfully fetched HTML. Conflicting canonical
findings list the distinct valid HTTP(S) destinations on each page. Repeated
declarations of the same normalized URL count once. Duplicate title findings
group pages within an origin by the exact parsed, nonblank title and list all
affected URLs. Title matching is case-sensitive.

Comparison verifies a canonical fix using the later page's canonical
destinations. It verifies a duplicate title fix once every previously affected
URL has a successful HTML observation with a known title and at most one
still uses the original title. Missing evidence leaves the finding unverified.

Additional on-page checks flag blank or absent meta descriptions, exact
duplicate nonblank meta descriptions within an origin, missing or multiple
HTML H1 elements, and absent canonical link tags in the HTML head. Multiple
H1 headings are a review finding. A declared canonical tag with an invalid
target still counts as a declaration for the missing-tag check.
New reports carry the meta description, H1 text (including empty headings),
and canonical declarations. Comparisons leave these findings unverified
when required observations are unavailable in an older or partial report.

Indexability checks combine generic robots metadata with Googlebot-specific
metadata and applicable `X-Robots-Tag` headers. The report preserves Googlebot
meta values with a `googlebot:` prefix. A restriction for a different crawler
does not by itself exclude a page from Google Search. A generic or Googlebot
`noindex` or `none` takes precedence over an explicit `index` or `all`.
See [Google's robots directives](https://developers.google.com/search/docs/crawling-indexing/robots-meta-tag).
Eligibility describes observed directives and does not prove indexing. Noindex is informational because it can be
intentional. Explicit index and noindex directives conflict when they apply
to the same crawler. Hreflang checks flag pages that declare valid alternates
without a self-reference and language codes that point to multiple distinct
normalized destinations.

Destination checks use HTTP responses recorded in the same crawl. CrawlSight
discovers pages through same-origin internal links. A canonical or hreflang
declaration alone does not schedule a request. API crawls can opt in to
following redirects within the approved origin and crawl scope.
For example, a canonical target linked from another crawled page can be
checked if the crawler visits it. An external target, a target skipped by
robots.txt, or a target beyond the crawl limits has no observed HTTP status.
Fetch errors also supply no HTTP status for these rules.

For observed targets, the audit flags HTTP 4xx and 5xx responses for canonical
and hreflang references, and HTTP 300, 301, 302, 303, 307, and 308 responses for
canonical references and internal links. The report includes the Location
header when available. To verify a fix, the later crawl must show either that
the original reference was removed or that the retained target returned HTTP
2xx. If the reference remains and the later report lacks a qualifying response,
the finding stays **Unverified**.

### Report schema compatibility

The JSON `schemaVersion` identifies the format. Within a version, existing
field names, types, meanings, and finding key structure are kept stable.
Readers should accept unknown fields and new rule IDs. New optional fields,
including timestamps and configuration added to version 1, can be absent in
older reports. Changes that break existing readers require a new version.

Findings are sorted by rule ID, source URL, target, and qualifier, with
message and evidence used for ties. URL coverage reflects crawl order within
each coverage state. Compare exports using the finding keys and observations,
since timestamps vary between runs.

The existing CSV options each define their own header and column order. A
breaking CSV change will use a new export option with its own format.

## Compare two crawls

Save a JSON report before making changes and another after recrawling. Compare
them in that order. The command reads local files without making HTTP requests.

```sh
java -jar backend/target/crawl-sight-0.9.0.jar compare before.json after.json
```

Findings are matched by stable key and grouped as **New**, **Still present**,
**Resolved**, or **Unverified**. A finding can be resolved only when the later
report has enough evidence. For example, a missing title requires a successful
HTML response with a nonblank title. A broken link requires evidence that the
source removed the link or the linked target now returns a successful response.
Hreflang reciprocity requires the original declaration to be gone or a confirmed
return link. Findings whose later evidence is missing or whose rule has no
resolution check appear as **Unverified**. A later hreflang finding whose
target could not be verified also appears in that group.

The command accepts schema version 1, including reports that predate the
optional crawl timestamps and configuration. Findings do not affect the exit
code. An unreadable, invalid, or unsupported report exits with code 1.

Add `--json <path>` to save the comparison for scripts while keeping the
terminal summary:

```sh
java -jar backend/target/crawl-sight-0.9.0.jar compare before.json after.json --json comparison.json
```

The comparison JSON has its own `schemaVersion` (currently 1). It contains
`originMismatch` and an ordered `changes` array with stable finding keys,
outcomes, messages, severity, and category. Each change has `before` and
`after` sections with the original finding evidence and coverage observations
for the source, applicable target, and any URLs in a grouped finding. A
`null` observation means the report has no coverage record for that URL.
An absent finding on one side has `null` finding evidence. Legacy reports
can also leave severity and category `null`. Use a new output filename.
An existing output or a write failure exits with code 1. Invalid option
syntax exits with code 2.

## Local report viewer

Build the executable with `mvn -f backend/pom.xml package`, then start the viewer:

```sh
java -jar backend/target/crawl-sight-0.9.0.jar view
```

Open the printed address, normally `http://127.0.0.1:8765`. Choose two JSON
audit reports and select **Compare reports**. Try the included
[sample before report](../demo/reports/full/before.json) and [sample after report](../demo/reports/full/after.json)
to explore 21 findings across all four comparison outcomes. This synthetic
demo combines on-page metadata, H1, indexability, hreflang, canonical, and
destination checks on one example origin.
The [v0.2.0 sample reports](../demo/reports) also work in the viewer.
Search findings by URL or keyword and filter by outcome, rule, severity, or category. The viewer selects the first visible finding and
shows before-and-after evidence side by side on wider screens. It paginates
large results and displays each report's crawl timing when available. When
the starting origins differ, the viewer and CLI warn and continue comparing. Follow the
[local hreflang demo](hreflang-demo.md) to generate example reports.

The viewer uses the same comparison logic as the CLI and listens only on
loopback. Reports are compared in memory on this device. The viewer makes
no outbound requests and accepts up to 32 MiB per comparison. Use `view <port>`
if the default port is in use, and stop it with **Ctrl+C** when finished.
