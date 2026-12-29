# Dashboard guide

CrawlSight provides a browser workspace for starting, monitoring, and cancelling
crawls, inspecting evidence from 52 technical SEO rules, and verifying changes
between audits.

**New crawl** and **Schedules** share page presets and advanced settings.
The default server accepts up to 50 pages. [Set server limits](api.md#crawl-limits)
before choosing 250 or 1,000. Larger budgets can exceed the report size limit
on densely linked sites. [See measured examples](memory-benchmark.md#phase-6-dashboard-and-dense-crawls).

Open a completed or historical audit to switch between **Findings**, **Action Plan**, **URL Explorer**,
**Sitemaps**, **Architecture**, **Professional Report** and **Exports**. Select a URL for observations and associated
findings. In Architecture, choose a direction and select a neighboring URL
to explore its links. The graph shows up to eight links at once. Paging reveals
more recorded links. Check the separate coverage warnings before interpreting
missing links, sitemap candidates or changes between audits.

Long addresses in Findings show a preview above the scrollable URL. Open a finding
for the recorded spelling. Search using readable multilingual text or the original
percent-encoded address. In Architecture, match numbered graph nodes to the same
numbers in the links table. Review query parameters before sharing a report.

### Interpreting findings

- **Eligible** means a successful HTML response has both recorded meta and header
  evidence and no applicable noindex directive. Actual search engine indexing remains unknown.
  An explicit noindex header also counts on non-HTML responses. Missing directive
  evidence without an observed restriction is **Unknown**.
- **Exact duplicate content** compares normalized extracted text. CrawlSight uses a
  single main region where available and otherwise inspects the body, including
  sibling articles. Compare the pages visually before deciding to consolidate them.
- **Hreflang** language codes are case-insensitive. Repeated declarations for the
  same language and destination produce one reciprocity finding.

### Professional reports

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
[Priority policy and API](api.md#action-plan) explain how reach and
evidence affect the order.

Open **Remediation steps and verification** in Findings or the Action Plan to
review the evidence, recommended fix and checks to run afterward. **Copy
recommendation** includes the observed URL and guidance. Review the text before
sharing URLs that contain sensitive parameters. For grouped issues, check each
finding before applying the example to other pages. Unverified findings show
evidence checks first.

## Historical insights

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

## Exporting an audit

Open **Exports** on a completed or historical audit. Generation runs in a local
browser worker. Keep the tab open until the download starts, or use **Cancel
export**. Optional client and website names are shared with Professional Report
while the audit stays open. Inspect the results for private URLs before sharing.

| Format | Contents |
| --- | --- |
| PDF | Executive assessment, crawl coverage, prioritized work, supporting evidence, investigation tasks and verification checklist. Use the bookmarks and action links to navigate. Representative page labels link to the original URLs. Match numbered labels such as U01 to full addresses in the technical appendix. |
| Excel | Ten sheets covering summary, prioritized issues, affected URLs, findings, URL evidence, metadata, indexability, hreflang, sitemaps and internal links. Very long cells reference numbered parts on an additional **Long values** sheet. |
| CSV | One selected dataset with quoted UTF-8 fields and spreadsheet formula protection. |
| JSON | Versioned enriched report with structured recommendations, sections and datasets represented by headers and rows. Use **Download JSON report** for the original schema-v1 audit used by Compare. |

### Reading the PDF

The PDF separates confirmed findings from checks that still need evidence.
If the same pages have noindex directives and lack canonical links, the report
groups them for review. A **Client decision first** label asks you to confirm
whether those pages should appear in search. The original priority stays visible.

Redirects are grouped by target. The report shows up to three source pages per
target. To find every pair, export Excel with all priorities selected and filter
the **Findings** sheet by `INTERNAL_LINK_REDIRECT`. A last known destination
is not a verified final response. Repeated double slashes can point to shared
navigation code. Check the original links before editing a template.

The scope section separates failed requests from responses without HTML evidence.
File extensions suggest a format but do not establish the response's content type.
For very large audits, PDF generation stops above 10,000 relationship rows across
indexing policy, redirect and hreflang evidence. Use the workbook or reduce scope.

PDF filenames use the website name or audited hostname. Select **Include audit
timestamp in filename** to distinguish recurring audits by their recorded UTC
time. The preview updates as you type. An audit with no usable timestamp
cannot use this option. Latin, Greek, Cyrillic and simple Arabic labels use
embedded fonts. Complex or unsupported scripts may use browser-rendered images,
which depend on installed fonts and cannot be searched as text.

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

## Dashboard screenshots

These examples use a local test site. The two audits used different page
budgets, so the comparison flags a change in coverage.

[Findings and evidence](images/audit-evidence.png) · [Action Plan](images/action-plan.png) ·
[Professional Report](images/professional-report.png) · [Exports](images/audit-exports.png) ·
[Trends](images/audit-trends.png) · [Comparison](images/audit-comparison.png)

![CrawlSight dashboard showing recent crawl activity and the latest audit](images/dashboard-overview.png)

## Running locally

Start the packaged server with Java 21 or newer, then open
[the local dashboard](http://127.0.0.1:8080/dashboard/).

```sh
java -jar crawl-sight-1.0.0.jar serve
```

Temporary mode supports live crawls, retained reports, and comparisons of
uploaded reports. [Set up PostgreSQL](database.md) for persistent jobs,
website history, trends, saved-report comparisons, and audit deletion. PostgreSQL mode also supports recurring audits, automated regression comparisons,
and persistent local notifications. Open **Schedules** to create a recurring audit,
**Monitoring** to inspect evidence, and **Notifications** to review alerts. See the
[monitoring limits and recovery behavior](database.md#monitoring-resource-limits). The CLI
and standalone `view` command run independently of the dashboard and database.

The dashboard uses React and TypeScript, built by Vite and packaged in the
Spring Boot JAR. It calls the same-origin `/api/v1` API, which runs bounded
crawler jobs and the Java audit engine. PostgreSQL stores jobs and reports
when enabled.

## Try a comparison

In **Compare**, choose **Upload JSON reports** if PostgreSQL mode is enabled,
then load [before.json](../demo/reports/full/before.json) and
[after.json](../demo/reports/full/after.json). The sample covers New, Still present,
Resolved, and Unverified. The missing title on the contact page is verified
as resolved. The Turkish hreflang target remains unverified because the later
crawl did not inspect it. See the [machine-readable comparison](../demo/dashboard/comparison-example.json).

The server listens on loopback and is intended for local use. API crawls
attempt up to 50 pages per run by default and inspect response HTML without executing
page JavaScript. Destination checks depend on observed coverage. Different
crawl budgets or coverage can change findings counts, and unverified checks
need further evidence.
