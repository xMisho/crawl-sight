# Local HTTP API

Use Java 21 or newer. Build the JAR and start the API explicitly from the repository root.

```sh
mvn -f backend/pom.xml package
java -jar backend/target/crawl-sight-1.0.0.jar serve
```

In a second terminal, check the server status.

```sh
curl -i http://127.0.0.1:8080/api/v1/status
```

The API listens on IPv4 loopback. Use `serve <port>` to select a port or
`serve 0` to let the OS reserve an available port. The command prints the
actual address. Use that address in the examples below if the port differs.
Stop the server with Ctrl+C. The standalone inspection, crawl, and comparison
commands still work, and `view` launches the local report viewer.

CrawlSight v1.0.0 uses API routes under `/api/v1` and schema-v1 audit reports.
Schema-v1 reports from earlier releases remain compatible. Standard server
mode retains jobs and reports in memory. Start with `serve --postgres [port]`
to enable persistent jobs, audit history, and durable storage limits.

## Status and errors

`GET /api/v1/status` returns HTTP 200. In temporary mode the response is:

```json
{
  "service": "CrawlSight",
  "status": "ok",
  "apiVersion": 1,
  "capabilities": {
    "storageMode": "memory",
    "historicalAudits": false
  }
}
```

PostgreSQL mode reports `storageMode: "postgresql"` and `historicalAudits: true`.
The fields describe configured capabilities. Individual history requests may
still return HTTP 503 during a database outage.

API errors use the HTTP status and a JSON object with a machine-readable
`code` and a human-readable `message`. Clients can branch on the status
and code. For example, an unknown endpoint returns HTTP 404.

```json
{"code":"NOT_FOUND","message":"No endpoint matches this request."}
```

## Crawl jobs

Submit an authorized public site. A successful submission returns HTTP 202
with a job snapshot and a relative `Location` header for its status URL.

```sh
curl -i http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  --data '{"url":"https://example.com/","maxPages":10,"delayMillis":1000}'
```

### Crawl limits

The request requires `url`. Use either `maxPages` or `preset` (`SMALL` = 50,
`MEDIUM` = 250, `LARGE` = 1000). Omitting both requests 20 pages.
`delayMillis` accepts 100–10000 and defaults to 1000. The default server still
accepts up to 50 pages, discovers up to 1000 URLs, holds up to 250 pending URLs,
and gives jobs 120 seconds from execution start.

CrawlSight reads server response HTML without rendering JavaScript. The page
budget counts attempts, including failed requests. Discovery, queue and time
limits can reduce coverage further. Read the running configuration with
`GET /api/v1/jobs/limits`.

Configure the server with JVM properties before `-jar`:

| Property under `crawlsight.crawl` | Default | Allowed |
| --- | ---: | --- |
| `max-pages` | 50 | 1–1000 |
| `max-discovered` | 1000 | Page ceiling up to 10000 |
| `max-pending` | 250 | 1 up to the lower of discovery cap and 2000 |
| `timeout-seconds` | 120 | 1–3600 |

For example, enable the Large preset with
`java -Dcrawlsight.crawl.max-pages=1000 -Dcrawlsight.crawl.max-discovered=4000 -Dcrawlsight.crawl.timeout-seconds=1200 -jar crawl-sight-1.0.0.jar serve`.
Set the timeout with request pacing and destination latency in mind.
Larger budgets still enforce the 8 MiB serialized API report limit and database
quotas. Dense discovery can exhaust the queue or discovery cap before reaching
the page budget. Recovered jobs preserve their stored frontier limits and fail
visibly if those limits exceed the current server configuration.

| Method and path | Response |
| --- | --- |
| `GET /api/v1/jobs/limits` | Effective server ceilings as `maxPages`, `maxDiscovered`, `maxPending` and `timeoutSeconds` |
| `GET /api/v1/jobs` | Array of retained job snapshots, in submission order |
| `GET /api/v1/jobs/{id}` | Current state, timestamps, optional reason, and progress counts |
| `POST /api/v1/jobs/{id}/cancel` | Snapshot after cancellation or the existing terminal snapshot |
| `GET /api/v1/jobs/{id}/report` | Schema v1 audit JSON, compatible with the CLI and viewer |

Job states are `QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`, `CANCELLED`,
and `TIMED_OUT`. Progress includes pages attempted, URLs discovered, URLs pending, and URLs
skipped by robots.txt. Completed reports include crawl coverage even when
the robots policy blocked the crawl. Active, cancelled, failed, or timed-out
jobs return HTTP 409 for the report route. Unknown or evicted jobs return HTTP 404.

If serialization exceeds the 8 MiB per-report limit, the accepted job ends
in `FAILED` with `errorCode: "REPORT_SIZE_LIMIT_EXCEEDED"` and a readable
`reason`. Reduce the page budget or narrow the scope before retrying. The job
report, architecture and graph export routes return HTTP 409 with that same
value in `code`. No partial report is saved, so the history report route
returns HTTP 404. This failure is separate from aggregate database quotas.
The job error code is optional. Older jobs and other failure types may only
have a reason. Scheduled failure notifications include `details.errorCode`
when available.

## Compare reports

`POST /api/v1/compare` accepts a JSON object containing two schema-v1 audit
reports in `before` and `after`. It returns the same comparison result as the
local viewer, including the ordered `changes` array and an `originMismatch`
warning when applicable. Each change has a stable finding key, status,
message, severity, and category. Use the original reports to inspect page
observations, or use the CLI comparison export to save the full evidence.

```sh
jq -n --slurpfile before demo/reports/full/before.json \
  --slurpfile after demo/reports/full/after.json \
  '{before: $before[0], after: $after[0]}' |
  curl -sS http://127.0.0.1:8080/api/v1/compare \
    -H 'Content-Type: application/json' --data-binary @-
```

Comparison runs locally without making crawl requests. Invalid reports
return HTTP 400 with `INVALID_REPORT`. The combined request limit is 20 MiB,
and the server permits two comparisons at once, including request reading.
Additional requests return HTTP 429 with `COMPARISON_BUSY`.

## Rule catalogue

`GET /api/v1/rules` returns an array of `id` and `category` values, sorted
by ID, from the rules registered in the running audit engine. IDs match
finding keys. Severity belongs to individual findings and can vary by outcome.

## Request and job safeguards

The API accepts only the exact IPv4 loopback Host and the port bound by the
server, including with `serve 0`. Forwarded headers do not change the trusted
address. A state-changing request may omit Origin for CLI use. When Origin is
present, it must match the exact loopback origin. Requests with a body on a
state-changing method must use `application/json`. The listener applies these
checks before dispatch. The API caps request bodies at 16 KiB, with a separate
20 MiB limit for comparison submissions. Both limits apply to chunked requests.
Oversized requests return HTTP 413 with `REQUEST_BODY_TOO_LARGE` before dispatch.
The connector may reject malformed HTTP headers
before an API error can be returned.

The service uses two crawl workers and eight queue slots, with a two-minute
execution timeout measured from worker start. Cancellation removes queued
work and interrupts running work. A running worker holds its slot until it
returns. Audit rules check for cancellation while scanning page evidence and
during finding ordering. Terminal jobs expire after 15 minutes. The service retains up to
20 terminal jobs and 24 MiB of report data, with an 8 MiB limit per report.
It evicts the oldest eligible jobs to stay within the count and byte budgets.
The 24 MiB budget covers stored report bytes. Total JVM memory also includes
active crawl data, in-flight serialization, and HTTP buffers.

DNS admission uses two resolver threads and four queue slots. Requests get
three seconds to finish admission, including time in that queue. Saturation
or timeout returns HTTP 503 without creating a job. A native resolver call
that ignores interruption continues to occupy its slot until it returns.

Destination admission accepts HTTP(S) URLs on standard ports and requires
every DNS result to be a permitted public address. The job worker receives the
approved addresses along with the URL. The crawler's approved-destination
entry point uses those same addresses for the entire crawl, including
[robots.txt and its same-origin redirects](cli.md#robotstxt-handling).
The transport keeps the URL hostname for the HTTP Host header,
TLS SNI, and certificate verification. It connects directly and restricts
requests to the approved origin and port. The transport never falls back to
system DNS. When page redirect following is enabled, the crawler admits each
redirect target through its same-origin frontier. A crawl of another origin
needs separate admission.
The standalone CLI retains its existing HTTP behavior.

The integration tests authorize one exact IPv4 loopback fixture origin
through test construction. Server mode uses the public-destination policy.

## Crawl-job outcomes

| Scenario | Contract |
| --- | --- |
| Crawl accepted | Return HTTP 202 with the job ID. |
| Queue full | Return HTTP 429. |
| Invalid crawl configuration | Return HTTP 400. |
| Prohibited destination | Return HTTP 403 before making a crawl connection. |
| Unknown job ID | Return HTTP 404. |
| Report requested before completion | Return HTTP 409. |
| Queued job cancelled | Remove it from the queue and mark it cancelled. |
| Running job cancelled | Request cooperative termination. |
| Cancellation races with completion | An atomic transition determines the final state. |
| Job timeout | Stop execution and record a timeout reason. |
| Retention limit reached | Evict eligible terminal jobs. |
| Server shutdown | Stop accepting jobs and terminate workers gracefully. |

## Historical audits

The history endpoints are available in PostgreSQL server mode under
`/api/v1/history`. Report IDs are the UUIDs of the jobs that produced them.
The existing `GET /api/v1/jobs/{id}/report` endpoint also serves persisted reports.

| GET path | Result |
| --- | --- |
| `/websites` | Websites with at least one persisted report |
| `/websites/{websiteId}/jobs` | Jobs across the website's origins, newest submission first |
| `/reports/{jobId}` | Original versioned JSON report |
| `/compare?before={jobId}&after={jobId}` | Comparison using the same engine as `POST /api/v1/compare` |
| `/reports/{jobId}/summary` | Finding totals by severity and category, plus URL counts by coverage state |
| `/websites/{websiteId}/summary` | Summary for the most recently completed audit |
| `/websites/{websiteId}/trends?from=YYYY-MM-DD&to=YYYY-MM-DD` | Latest eight completed audits with stored reports, oldest first. Both UTC dates are optional and inclusive. |
| `/progress?before={jobId}&after={jobId}` | Counts by rule and comparison status for two different saved audits. `CONFIRMED_NEW` is a subset of `NEW`. |

Trend points include the job ID, completion time, page limit and compact
metrics. Priority counts group findings by rule. Distinct affected URL totals
and per-priority counts can overlap across priorities. Indexability uses
successful HTML and recorded robots directives. Undetermined responses include
redirects, non-HTML responses and missing evidence. HTTP 4xx and 5xx responses
are counted separately. Configuration and URL coverage warnings compare
adjacent points within the selected range. Progress uses the existing regression
verifiers and treats cross-origin results as unverified. Both routes share the
two-request analysis limit. Full reports are not returned.

Website and job listings accept a zero-based `page` and a `size` from 1 to 50.
The defaults are page 0 and size 20. Each response includes `items`, `page`,
`size`, and `hasMore`. An unknown website or missing persisted report returns
HTTP 404. A valid page beyond the available results returns an empty list.

### Deleting a historical audit

`DELETE /api/v1/history/reports/{jobId}` deletes the completed crawl job and
its saved report atomically. It returns HTTP 204 with no body. A job with no
persisted report returns HTTP 404 and remains intact. Browser requests follow
the same Host and Origin checks as other state-changing requests.

Job admission returns HTTP 507 with `JOB_STORAGE_FULL` when the persistent job
quota is reached. An accepted job that exceeds the report quota at completion
ends in `FAILED` and has no saved report. See [database setup](database.md)
for retention and quota settings.

## Advanced crawl scope

Set an optional `scope` object in manual job requests and schedule create or
update requests. Save that object on a schedule to reuse it for recurring
audits. A missing scope uses the original single-seed, whole-origin behavior,
preserves query parameters and records redirects without following them.

```json
{
  "url": "https://example.com/docs/",
  "maxPages": 50,
  "scope": {
    "subdirectory": "/docs",
    "maxDepth": 4,
    "additionalSeeds": ["https://example.com/docs/start"],
    "includePaths": ["/docs"],
    "excludePaths": ["/docs/archive"],
    "excludeRegex": ["[?&]preview="],
    "excludeParameters": ["session"],
    "removeTrackingParameters": true,
    "maxQueryVariantsPerPath": 20,
    "maxRedirectHops": 3
  }
}
```

- Path rules match a segment prefix. Regex rules use RE2 syntax and search the
  raw path followed by the normalized query. Exclusions win. When an inclusion
  list is configured, at least one inclusion rule must match. Each pattern
  list is limited to 16 entries of at most 256 characters.
- Up to 16 additional absolute seeds must share the primary URL's approved
  origin and pass its filters. Seeds are depth zero. Links and followed
  redirects advance depth by one, and use the same breadth-first frontier.
- Tracking removal strips common UTM fields and click IDs. Custom exclusions
  match decoded parameter names. The remaining query order, repeated keys, and
  encoded values are preserved. The optional per-path variant limit counts
  query-bearing URLs; the global frontier limits still apply.
- Redirect following is opt-in and bounded to 10 hops. Every additional
  request consumes the page budget and obeys robots.txt, request pacing, scope,
  and the pinned origin. The report keeps original statuses and Location
  declarations. Its redirect chains describe observed hops and mark cycles.
- Schema-v1 reports add effective scope, bounded filtered URL evidence, and
  observed redirect chains. Robots skips remain separate. Automated regression
  baselines require matching scope settings. Legacy jobs and schedules migrate
  with the original defaults.


## Advanced SEO rules

The audit catalogue includes metadata length guidance, repeated declarations,
indexability relationships, normalized content duplication, image alt attributes,
document language, redirect chains and loops, internal 5xx links, and potential
soft 404s. Word counts use the main content element when available and otherwise
use body text excluding navigation and similar elements. Thin content and soft
404 indicators are recommendations for review. An empty decorative alt attribute
does not trigger the missing-attribute rule.

Use `scope.metadataThresholds` on manual jobs or schedules to customize title
and meta description length guidance. The values count Unicode code points and
must be ordered within 0–1000. Defaults are 30–60 for titles and 70–160 for
descriptions. These are CrawlSight recommendations.

```json
{ "scope": { "metadataThresholds": {
  "minTitle": 25, "maxTitle": 65, "minDescription": 60, "maxDescription": 170
} } }
```

Schema-v1 reports retain compact content metrics and a normalized visible-text
fingerprint. Redirect output includes completeness, loop status and the terminal
status when observed. Historical comparisons require the observations needed by
each rule. A change in metadata thresholds makes length findings unverified.
Duplicate or invalid sitemap findings can be verified after a complete sitemap
inventory has reprocessed the implicated documents.

## XML sitemap discovery and auditing

Enable sitemap assistance in the same `scope` object accepted by manual jobs
and schedules. With `enabled: true`, the crawler checks robots.txt declarations
and the standard locations `/sitemap.xml`, `/sitemap_index.xml`, and
`/sitemap.xml.gz`. Supply up to eight additional same-origin sitemap URLs:

```json
{
  "url": "https://example.com/",
  "maxPages": 50,
  "scope": {
    "sitemaps": {
      "enabled": true,
      "urls": ["https://example.com/additional.xml"]
    }
  }
}
```

Sitemap documents share the existing pinned origin, robots policy and request
pacer. Sitemap requests have a separate cap of 16 documents and up to four
nested index levels. They count toward the job timeout. HTTP response bodies
and expanded gzip content are each capped at 2 MiB per document. Discovery
retains up to 2,000 URL declarations per job. XML DTDs and external entities
are disabled. Sitemap document redirects are reported as retrieval errors.

The crawl processes its seed and link frontier before adding sitemap-only
URLs. Sitemap page requests share the page and frontier budgets, URL filters,
query rules and robots checks. A sitemap alone supplies no internal link
depth. With a finite depth limit, the crawler can inspect a sitemap-only URL
directly and leaves its outgoing links outside the traversal. Document fetches
can be outside a configured subdirectory, while every listed page must pass
the page scope rules.

The optional schema-v1 `sitemap` section reports document outcomes, declared
and unique URLs, fetch results, original declarations and lastmod values.
Robots exclusions, scope exclusions, errors, and unverified URLs are listed
separately. Potential orphan candidates are successfully fetched sitemap URLs
without an observed incoming internal link or seed provenance. Scope, crawl
limits, robots rules and fetch errors can leave the link graph incomplete.

Sitemap findings cover observed 4xx and 5xx statuses, redirects, noindex,
canonical targets elsewhere, and duplicate or invalid declarations. Status and
metadata findings require a fetched response. Comparisons use compatible
scope and observed sitemap evidence; older reports and unfetched pages leave
changes unverified. Scheduled jobs store the sitemap options with their scope,
and automated regression baselines require matching settings.

## Schedule management

PostgreSQL mode exposes `/api/v1/schedules`. List and job-history endpoints
return `items`, `page`, `size`, and `hasMore`. Pages start at zero, and
sizes range from 1 to 50.

| Method | Path | Result |
| --- | --- | --- |
| GET | `/schedules` | Paginated schedules |
| POST | `/schedules` | Created schedule with HTTP 201 |
| GET | `/schedules/{id}` | Schedule configuration and admission status |
| PUT | `/schedules/{id}` | Updated configuration |
| DELETE | `/schedules/{id}` | HTTP 204 |
| POST | `/schedules/{id}/pause` | Paused schedule |
| POST | `/schedules/{id}/resume` | Enabled schedule |
| POST | `/schedules/{id}/run` | Accepted crawl with HTTP 202 and a job location |
| GET | `/schedules/{id}/jobs` | Paginated crawl history with job states and failure reasons |

Create and update take a JSON body containing `url`, `recurrence` (`DAILY`,
`WEEKLY`, or `CUSTOM`), optional `maxPages` or `preset` as above, optional `delayMillis`, and optional
`nextRunAt` as an ISO 8601 UTC instant. Custom recurrence requires
`intervalSeconds` between 900 and 2592000. Create accepts `enabled` and
defaults to enabled and due immediately. Update preserves the next execution
unless a new instant is supplied. Changing recurrence requires a new instant.

Pause blocks automatic admissions. Resume keeps the existing cadence and
coalesces missed occurrences. Edits apply to future jobs. Deletion removes
the schedule while preserving existing jobs and their audit reports. Queued
and running jobs continue through all three operations.

Run now works on paused schedules and leaves the recurring timestamp intact.
Concurrent admission is serialized per schedule. An active job or conflicting
edit returns HTTP 409. A full queue returns HTTP 429. Storage quota failures
return HTTP 507. The schedule quota defaults to 100 and can be configured with
`CRAWLSIGHT_SCHEDULES_MAX_COUNT`. Destinations are validated when saved and
again on admission. Schedule status includes the last admitted job ID, next
execution, retry timestamp, and any automatic admission failure.

## Monitoring and notifications

These endpoints are available in PostgreSQL mode. List responses use zero-based
`page` and `size` from 1 to 50, with `items` and `hasMore`.

| Method | Path | Result |
| --- | --- | --- |
| GET | `/regressions` | Regression summaries, optionally filtered by `scheduleId` |
| GET | `/regressions/{auditId}` | Summary and stored before-and-after evidence |
| GET | `/notifications` | Notifications filtered by optional `unread`, `type`, `severity`, and `scheduleId` |
| GET | `/notifications/unread-count` | `unreadCount` |
| POST | `/notifications/{id}/read` | Notification with its persistent `readAt` timestamp |
| POST | `/notifications/read-all` | `markedRead` count |

A regression notification groups the confirmed findings from one audit and uses
the highest severity among them. It includes rule IDs, URLs and a path to the
stored comparison. Scheduled job failures and timeouts alert on the terminal
transition. Intentional cancellations produce no alert. Automatic destination
rejections alert once per scheduled occurrence. Queue, quota and validation
availability problems defer the occurrence briefly and alert only if the same
blocker is observed again after at least five minutes. The event identity uses
the occurrence and blocker code, so repeated sweeps keep the same alert.

Notifications are local records. A report or schedule can be removed while its
notification remains available, in which case the linked resource returns 404.

Regression detail can return `evidenceUnavailable` with a reason when full
evidence could not be retained or read. The summary and any confirmed alert
remain available. At most two detail requests are served concurrently.
See [monitoring limits](database.md#monitoring-resource-limits).

### Website architecture

New reports can include an `architecture` section with seed URLs, observed shortest-link depths,
a depth distribution, URL-level link counts, directed edges and sampled anchor evidence.
Set `scope.architectureDepthThreshold` to an integer from 1 to 100 to change the depth recommendation
threshold (default 3). This does not change crawl traversal limits. A URL without an observed path
from a seed has a null depth, including sitemap-only URLs. Self-links appear in outgoing counts
and are excluded from incoming counts.

Append `/architecture` to a completed job or saved report endpoint to page through the graph.
Use `collection=pages|edges|incoming|outgoing`, a zero-based `page`, and `size` from 1 to 50.
The directional collections require the exact normalized `url`. For edge collections,
use `order=recorded` (default), `occurrences` (highest first), `source` or `target`
(ascending URL). Ordering follows filtering and precedes pagination.
Append `/architecture/export`
to the report endpoint to download the complete architecture section as JSON. Older reports
without architecture return HTTP 404 for these resources.

Two architecture, action plan, trend or progress requests can run at a time across job and history routes,
including exports. Admission occurs before report retrieval. Excess requests
receive HTTP 429 with `code: "ARCHITECTURE_BUSY"` and `Retry-After: 1`.
The job status endpoint uses no graph slots.

Architecture observations are capped at 128 distinct destinations per inspected page, 4,000
graph edges and 10,000 URL rows. The graph stores up to two anchor samples per edge and excludes
graph URLs longer than 1,024 characters. Anchor checks use observed HTML text, accessible
labels, image alt text and link titles. They do not run a browser accessibility tree.
Truncation and incomplete crawl coverage make absence-based conclusions inconclusive.
A potential orphan is a sitemap-listed page with no observed incoming links under the recorded
coverage. Links from pages outside the observed crawl can still exist.

### Action plan

Use `GET /api/v1/jobs/{id}/report/action-plan` for retained and persisted
audits or `GET /api/v1/history/reports/{jobId}/action-plan` for saved audits.
Both derive a summary on demand from schema-v1 data. No additional report
or database record is written. The two requests share the existing graph
admission limit. Retry HTTP 429 responses after one second.

The response contains `issues` (at most 52) and audit-wide `limitations`.
Each issue includes its rule, category, highest observed severity, the set of
observed severities, priority, baseline, rationale and evidence limitations.
`sampleIndex` is a zero-based index into the original report's findings,
preferring the first confirmed observation. The message preview is capped at
240 characters. The dashboard uses the existing report for evidence and shows
ten issues or affected URLs per page.

Count distinct source URLs per rule. For duplicate titles, descriptions and
content, count the members in `evidence.urls` instead. Invalid sitemap entries
count the declaring documents. Counts include unverified observations, with a
separate `unverifiedCount`. The affected percentage describes observed reach,
not a sitewide estimate. For example, reciprocity uses pages with valid
hreflang declarations, while invalid hreflang includes malformed declarations.
Missing denominators yield null counts and percentages. An empty list means
no recognized issues were recorded within the available evidence.

| Priority | Baseline meaning |
| --- | --- |
| P1 Critical | Direct indexing conflicts or crawl loops |
| P2 High | Important technical SEO issues |
| P3 Medium | Context-dependent optimization issues |
| P4 Low | Minor or advisory observations and checks awaiting verification |

[IssuePriority.java](../backend/src/main/java/com/crawlsight/analysis/IssuePriority.java)
lists every rule's baseline and applicable population. Original severities stay
unchanged. Missing canonical declarations start at P3 because unique pages may
need no change. Conflicting declarations remain P2. Unverified-only groups and groups with no severity or affected URL
evidence receive P4. Incomplete coverage or mixed verification prevents reach
escalation. Confirmed direct conflicts retain P1 even when unrelated pages
were not fetched.

For complete evidence, broad reach requires at least five distinct affected
URLs **and** at least 20% of the rule's observed eligible population. A P3
issue of at least medium severity can then reach P2. Only high-severity
sitemap 5xx and noindex findings can rise from P2 to P1. Advisory warnings
keep P4 regardless of reach. Ties sort by descending affected URL count,
then rule ID.


### Recommendation data

The dashboard reads a [JSON registry](../dashboard/src/features/reports/recommendations.json)
keyed by the 52 rule IDs returned by `GET /api/v1/rules`. Each entry contains
`label`, `explanation`, `impact`, `action` and ordered string arrays named
`steps`, `verification` and `caveats`.

For a selected schema-v1 finding, [buildRecommendation](../dashboard/src/features/reports/recommendation.ts)
derives a serializable object with those fields plus `rule`, `mode` (review or
verify), `source`, optional `target` and `qualifier`, `context` and `related`.
Verify mode substitutes evidence checks for corrective steps. The Action Plan
uses the representative finding at `sampleIndex`. For individual instructions,
resolve each finding separately. Related URL previews include at most five
entries and strings from the audit are shortened to 512 characters plus an
ellipsis. Always use the original report for exact URLs.

The registry is applied at display time, including to historical audits.
No recommendation text is persisted or appended to report downloads.
