# CrawlSight

CrawlSight is a local technical SEO crawler. Audit a website, prioritize issues,
share a report and check fixes against a later crawl.

[What's new in v0.9.0](docs/release-notes-v0.9.0.md) · [Action Plan](docs/images/action-plan.png) · [Professional report](docs/images/professional-report.png) · [Exports](docs/images/audit-exports.png) · [Historical trends](docs/images/audit-trends.png)

## Download

Find the executable JAR on [GitHub Releases](https://github.com/xMisho/crawl-sight/releases).
Running it requires Java 21 or newer. The report viewer and sample reports are
included starting with v0.2.0. You can compare the samples without running a crawl.

## Interactive dashboard

CrawlSight provides a browser workspace for starting, monitoring, and cancelling
crawls, inspecting evidence from 52 technical SEO rules, and verifying changes
between audits.

**New crawl** and **Schedules** share page presets and advanced settings.
The default server accepts up to 50 pages. [Set server limits](docs/api.md)
before choosing 250 or 1,000. Larger budgets can exceed the report size limit
on densely linked sites. [See measured examples](docs/memory-benchmark.md#phase-6-dashboard-and-dense-crawls).

Open a completed or historical audit to switch between **Findings**, **Action Plan**, **URL Explorer**,
**Sitemaps**, **Architecture**, **Professional Report** and **Exports**. Select a URL for observations and associated
findings. In Architecture, choose a direction and select a neighboring URL
to explore its links. The graph shows up to eight links at once. Paging reveals
more recorded links. Check the separate coverage warnings before interpreting
missing links, sitemap candidates or changes between audits.

**Professional Report** presents the audit scope, observed response and
indexability counts, priority distribution, technical analysis and a remediation
roadmap. Enter optional client and website names, then choose **Print report**
to use the browser's print dialog. Names last only while the audit stays open.
Review the displayed URLs and scope settings before sharing.

The report groups findings by rule and shows up to three distinct affected
URLs per issue. Recommendations describe a representative example. See
Action Plan for the full recorded lists. Historical audits use their saved
evidence with the current priority policy and recommendation wording.
Eligibility does not establish actual search engine indexing.

**Action Plan** groups findings by rule and counts each affected URL once per
rule. Its four cards count issues. Expand an issue for the priority rationale,
coverage limits and representative evidence, then open a URL in the explorer.
[Priority policy and API](docs/api.md#action-plan) explain how reach and
evidence affect the order.

Open **Remediation steps and verification** in Findings or the Action Plan to
review the evidence, recommended fix and checks to run afterward. **Copy
recommendation** includes the observed URL and guidance. Review the text before
sharing URLs that contain sensitive parameters. For grouped issues, check each
finding before applying the example to other pages. Unverified findings show
evidence checks first.

### Historical insights

In PostgreSQL mode, open a saved website and use **Audit trends**. Select an
inclusive UTC date range to see the latest eight completed audits in that
window. Switch between impact, technical status, and severity and coverage.
Open a numbered audit or choose a consecutive pair under **Remediation progress**
to inspect the underlying comparison. Temporary mode supports comparing two
uploaded JSON reports without creating a saved history.

Priority filters use each audit's current Action Plan classification. Impact
counts include unverified checks. The affected URL count deduplicates across
selected rules. Recurrence requires confirmed observations of the same rule in
at least two audits, which may involve different pages. Technical metrics always
cover the whole audit. Check coverage warnings before interpreting increases.
A newly observed finding is a confirmed regression only when earlier evidence
supports that conclusion. Missing evidence cannot establish a fix.

### Exporting an audit

Open **Exports** on a completed or historical audit. Generation runs in a local
browser worker. Keep the tab open until the download starts, or use **Cancel
export**. Optional client and website names are shared with Professional Report
while the audit stays open. Inspect the results for private URLs before sharing.

| Format | Contents |
| --- | --- |
| PDF | Executive summary, limitations, technical analysis and remediation roadmap. Shows up to three example URLs per issue and shortens long URLs. Latin names use embedded Roboto. Names containing other scripts use browser-rendered images, which depend on installed fonts and cannot be searched as text. Check the preview before sharing. |
| Excel | Ten sheets covering summary, prioritized issues, affected URLs, findings, URL evidence, metadata, indexability, hreflang, sitemaps and internal links. Very long cells reference numbered parts on an additional **Long values** sheet. |
| CSV | One selected dataset with quoted UTF-8 fields and spreadsheet formula protection. |
| JSON | Versioned enriched report with structured recommendations, sections and datasets represented by headers and rows. Use **Download JSON report** for the original schema-v1 audit used by Compare. |

Priority filters narrow issues, affected URLs and findings. Summary totals and
URL-level datasets retain the full observed scope. The affected URL dataset
includes every recorded member for each selected issue. Current guidance is
based on a representative finding. Historical reports may lack link or sitemap
evidence. Missing data does not indicate a clean audit.

In **Compare**, select saved audits or upload original reports, filter changes,
then choose CSV or JSON. Downloads include all matching pages of changes.

The audit data export budget is 100,000 rows across selected datasets and
32 MiB for CSV or enriched JSON, or for uncompressed Excel row XML. These
limits are separate from the 8 MiB stored report limit. For oversized exports,
choose an individual CSV dataset or narrow issue priorities. Excel uses literal
text cells for audit strings. CSV prefixes formula-like fields with an apostrophe.
Use JSON when exact machine-readable values are required.

Screenshots use controlled local catalog audits with different page budgets.

![CrawlSight dashboard showing recent crawl activity and the latest audit](docs/images/dashboard-overview.png)

Start the packaged server with Java 21 or newer, then open
[the local dashboard](http://127.0.0.1:8080/dashboard/).

```sh
java -jar crawl-sight-0.9.0.jar serve
```

Temporary mode supports live crawls, retained reports, and comparisons of
uploaded reports. [Set up PostgreSQL](docs/database.md) for persistent jobs,
website history, trends, saved-report comparisons, and audit deletion. PostgreSQL mode also supports recurring audits, automated regression comparisons,
and persistent local notifications. Open **Schedules** to create a recurring audit,
**Monitoring** to inspect evidence, and **Notifications** to review alerts. See the
[monitoring limits and recovery behavior](docs/database.md#monitoring-resource-limits). The CLI
and standalone `view` command run independently of the dashboard and database.

The dashboard uses React and TypeScript, built by Vite and packaged in the
Spring Boot JAR. It calls the same-origin `/api/v1` API, which runs bounded
crawler jobs and the Java audit engine. PostgreSQL stores jobs and reports
when enabled.

[Audit evidence screenshot](docs/images/audit-evidence.png) ·
[Comparison screenshot](docs/images/audit-comparison.png) ·
[v0.6.0 dashboard demonstration video](demo/dashboard/crawlsight-v0.6.0.webm)

### Try a comparison

In **Compare**, choose **Upload JSON reports** if PostgreSQL mode is enabled,
then load [before.json](demo/reports/full/before.json) and
[after.json](demo/reports/full/after.json). The sample covers New, Still present,
Resolved, and Unverified. The missing title on the contact page is verified
as resolved. The Turkish hreflang target remains unverified because the later
crawl did not inspect it. See the [machine-readable comparison](demo/dashboard/comparison-example.json).

The server listens on loopback and is intended for local use. API crawls
attempt up to 50 pages per run by default and inspect response HTML without executing
page JavaScript. Destination checks depend on observed coverage. Different
crawl budgets or coverage can change findings counts, and unverified checks
need further evidence.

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
Each URL attempt counts toward the limit, including HTTP errors and network failures.
The summary lists each attempted URL and how many admitted URLs remain unvisited.
Redirect responses show their `Location` value and resolved destination when available.
The crawler reports redirects without following them.

The page limit counts fetch attempts. Two independent limits bound discovery:
`--max-discovered` caps the total unique URLs admitted, including the starting
URL (default 10,000), and `--max-pending` caps the number waiting in the queue
(default 2,000). The report names each limit that truncated discovery. A URL
omitted when the queue is full can be admitted if another page links to it
after space opens up.

Each crawl fetches the starting origin’s `/robots.txt` once and applies the
rules for `CrawlSight`. A 404 or 410 allows crawling. Other unexpected statuses,
including redirects, and connection failures stop the crawl with exit code 1. Robots skips are
reported separately and do not count toward the page limit.

Crawl mode waits after each response or failed attempt before making another
request, including after the robots.txt fetch. The default is 1,000 milliseconds.
Override the crawl delay with `--delay-ms` and a positive integer. Site crawls,
robots.txt requests, and single-page inspections share an origin’s request
schedule within the application. Single-page inspections use the default delay.
Overlapping sessions honor the longest active delay, and an origin’s cooldown
survives the last session closing. Expired idle origins are removed when a new
session opens. Separate CLI processes have their own schedules.

### SEO evidence

The terminal shows every HTML canonical declaration, all `meta name="robots"`
values found in the HTML head, and all `X-Robots-Tag` response header values.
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

Try the [local three-language demo](docs/hreflang-demo.md) to reproduce a missing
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

Indexability checks read generic robots meta tags and X-Robots-Tag headers,
including crawler-scoped headers. Noindex is informational because it can be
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
[sample before report](demo/reports/full/before.json) and [sample after report](demo/reports/full/after.json)
to explore 21 findings across all four comparison outcomes. This synthetic
demo combines on-page metadata, H1, indexability, hreflang, canonical, and
destination checks on one example origin.
The [v0.2.0 sample reports](demo/reports) also work in the viewer.
Search findings by URL or keyword and filter by outcome, rule, severity, or category. The viewer selects the first visible finding and
shows before-and-after evidence side by side on wider screens. It paginates
large results and displays each report's crawl timing when available. When
the starting origins differ, the viewer and CLI warn and continue comparing. Follow the
[local hreflang demo](docs/hreflang-demo.md) to generate example reports.

The viewer uses the same comparison logic as the CLI and listens only on
loopback. Reports are compared in memory on this device. The viewer makes
no outbound requests and accepts up to 32 MiB per comparison. Use `view <port>`
if the default port is in use, and stop it with **Ctrl+C** when finished.

## Backend layout

The Java packages separate crawling, HTTP, HTML inspection, shared models,
analysis rules, and CSV export. Broken-link and hreflang findings implement
`SeoFinding`, whose key identifies the issue independently of the current
HTTP status or reciprocity outcome. To add a rule, implement `SeoRule` and
register it as a Spring component. The engine gives rules read-only page
observations after the crawl and displays new findings in the terminal.
Rules with exports can supply a dedicated CSV format. To confirm that a
finding disappeared, register a `ResolutionVerifier` for its rule ID. It receives
the original finding's evidence and the later crawl's page observations.
A missing verifier leaves the earlier finding unverified.

CrawlSight is a local CLI. Public use with untrusted URLs requires destination
controls and network egress restrictions. Pacing coordination currently works
within one process.

## Automated builds

GitHub Actions runs Maven `verify` on Java 21 for pushes to `main` and pull
requests targeting `main`. Locally, run `mvn -f backend/pom.xml clean verify`
to run the unit tests and launch the packaged JAR against a localhost fixture.
With Docker running, add `-Dcrawlsight.test.postgres=true` to include the
PostgreSQL Testcontainers suite, as CI does.

Maven’s `verify` phase generates the JaCoCo report at
`backend/target/site/jacoco/index.html`. Each successful CI run publishes a
`backend-coverage` artifact. See the [pre-engine coverage baseline](docs/coverage-baseline.md)
for line and branch coverage by package.

For scale measurements, see the [local memory benchmark](docs/memory-benchmark.md).

## Local HTTP API

Start the loopback-only API from the repo root once the JAR is built.

```sh
java -jar backend/target/crawl-sight-0.9.0.jar serve
curl -sS http://127.0.0.1:8080/api/v1/status
```

The API supports crawl jobs with live progress and cancellation, audit report
retrieval, local report comparison, and a catalogue of registered SEO rules.
See the [API documentation](docs/api.md) for examples, configurable crawl budgets,
advanced URL filtering, opt-in XML sitemap discovery and auditing, and error codes.

Use `serve --postgres` to persist crawl jobs and reports across restarts.
PostgreSQL mode also exposes website history, saved-report comparisons, and
audit summaries, with configurable retention and storage quotas.
See the [local PostgreSQL setup](docs/database.md).


## Dashboard development

Maven builds the React workspace with npm and packages it in the executable JAR.
Start the API with the command above and open `http://127.0.0.1:8080/dashboard/`
to see the live connection status. For PostgreSQL capabilities, start with
`serve --postgres` using the database setup guide.

The overview shows recent crawl activity and coverage from the latest available
audit. PostgreSQL mode adds saved website summaries and comparisons by audit
ID. Temporary mode keeps recent reports in memory and supports uploaded-report
comparisons. The comparison view explains its four outcomes and warns when
the audits used different budgets or observed different coverage.

From `dashboard/`, run `npm run typecheck` and `npm test` for the frontend
checks. With the packaged JAR built, run `npx playwright install chromium`
and `npm run test:e2e` to test the dashboard from the same origin as the API.
Keep Docker running for the browser test that starts a disposable PostgreSQL
database and verifies audit history across an API restart.
