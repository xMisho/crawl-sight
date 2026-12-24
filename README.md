# CrawlSight

CrawlSight is a local technical SEO crawler for auditing websites, prioritizing
fixes and checking what changed after deployment. Run the dashboard, CLI and
report viewer from one executable JAR.

[Download the latest release](https://github.com/xMisho/crawl-sight/releases/latest) · [Dashboard guide](docs/dashboard.md) · [Example audits](demo/reports/full)

## Run your first audit

Install Java 21 or newer. Download the JAR and run it from the download directory.
The example uses the v0.9.0 filename.

```sh
java -jar crawl-sight-0.9.0.jar serve
```

Open the [local dashboard](http://127.0.0.1:8080/dashboard/), select **New crawl**
and enter a website you have permission to audit. Start with a small sample.
To explore results without crawling, open **Compare** and load the
[before](demo/reports/full/before.json) and [after](demo/reports/full/after.json) reports.

## Know the limits

- **The dashboard and API default to a 50-page ceiling per crawl.** The server
  can allow up to 1,000 pages. New jobs request 20 pages unless you choose a budget. [Configure page, queue and timeout limits](docs/api.md#crawl-limits)
  before selecting a larger budget. The default timeout is 120 seconds.
- **CrawlSight does not execute JavaScript.** It inspects the HTML and headers
  returned by the server. Content, links and directives added by scripts may be absent.
- Crawls stay on the starting origin and respect [robots.txt](docs/cli.md#robotstxt-handling).
  Unvisited pages and unverified checks need further investigation.
- Temporary mode keeps recent audits in memory. [Enable PostgreSQL](docs/database.md)
  to retain history, schedule recurring audits and review regression alerts.

## From evidence to action

![CrawlSight Action Plan with prioritized technical SEO findings](docs/images/action-plan.png)

- **Investigate** findings from 52 rules across metadata, indexability,
  canonicalization, hreflang, sitemaps and internal linking.
- **Prioritize** work by impact and observed reach. Open an issue to see affected
  URLs, recommended steps and verification guidance.
- **Share** a PDF report, Excel workbook, CSV dataset or enriched JSON export.
- **Verify** changes with comparable crawls. Missing evidence stays unverified.

## Documentation

[Dashboard and exports](docs/dashboard.md) · [CLI and evidence](docs/cli.md) ·
[HTTP API](docs/api.md) · [PostgreSQL](docs/database.md) ·
[Build and test](docs/development.md) · [Performance measurements](docs/memory-benchmark.md)
