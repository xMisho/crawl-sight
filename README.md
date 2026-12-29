# CrawlSight

[![Latest release](https://img.shields.io/github/v/release/xMisho/crawl-sight?label=release&color=2563eb)](https://github.com/xMisho/crawl-sight/releases/latest)
[![Build status on main](https://img.shields.io/github/actions/workflow/status/xMisho/crawl-sight/backend.yml?branch=main&label=build)](https://github.com/xMisho/crawl-sight/actions/workflows/backend.yml?query=branch%3Amain)
[![Java 21 or newer](https://img.shields.io/badge/Java-21%2B-ea580c)](#run-your-first-audit)
[![License](https://img.shields.io/github/license/xMisho/crawl-sight?label=license&color=2563eb)](LICENSE)

CrawlSight is an open-source technical SEO crawler and auditing platform that
runs locally on your computer. It checks websites against 52 automated SEO rules,
shows the evidence behind each finding and recommends what to fix first.
Compare audits over time to see which issues you've resolved and spot regressions.

Built with Java 21, Spring Boot, React and TypeScript, with optional PostgreSQL
storage.

![CrawlSight Action Plan showing which issues to review first](docs/images/action-plan.png)

## Features

- 52 automated technical SEO rules.
- Prioritized action plans with URL-level evidence.
- Interactive dashboard and URL Explorer.
- Historical audit comparisons and regression detection.
- Scheduled audits and persistent history with PostgreSQL.
- PDF, Excel, CSV and JSON exports.
- Standalone executable JAR with no separate frontend installation.

## Run your first audit

You need **Java 21 or newer** and a browser. Check your Java version with
`java -version`. The dashboard is inside the JAR.

1. Download the `.jar` from [GitHub Releases](https://github.com/xMisho/crawl-sight/releases/latest).
2. Open a terminal in the download folder. For version 1.0.0, run the command below.
   If you downloaded a different release, use its filename.

   ```sh
   java -jar crawl-sight-1.0.0.jar serve
   ```

3. Leave the terminal open and visit [127.0.0.1:8080/dashboard/](http://127.0.0.1:8080/dashboard/).
4. Choose **New crawl**, enter a URL you have permission to crawl and start with
   20 pages. When the crawl finishes, open the report and select **Action Plan**.

If port 8080 is busy, run `java -jar crawl-sight-1.0.0.jar serve 8081` and
open [the dashboard on port 8081](http://127.0.0.1:8081/dashboard/).

**Before you stop the server**, download any reports you want to keep. By default,
CrawlSight stores jobs in memory and clears them when you exit with Ctrl+C.
[Set up PostgreSQL](docs/database.md) for saved history, scheduled audits and
regression alerts.

## Try a comparison without crawling a site

Save the sample [before](demo/reports/full/before.json) and
[after](demo/reports/full/after.json) JSON files. Open **Compare** and upload
both. The contact page now has a title, so CrawlSight marks that issue resolved.
The second crawl never reached the Turkish alternate page, so its language link
stays unverified.

## What the report covers

- The crawler reads HTTP headers and the HTML returned by the server. It
  **doesn't run JavaScript**. Links and content added by scripts can be missing.
- Crawls stay on the starting origin and respect [robots.txt](docs/cli.md#robotstxt-handling).
  The dashboard and API default to a **50-page limit** and a **120-second timeout**.
  [Adjust both limits](docs/api.md#crawl-limits) before starting a larger crawl.
- Open a finding to see the evidence and recommended checks. Use the PDF for
  the review meeting and the Excel workbook for the full list of affected URLs.
  CSV and JSON are also available. [See export options](docs/dashboard.md#exporting-an-audit).

## Documentation

[Dashboard](docs/dashboard.md) · [Command line](docs/cli.md) ·
[Local API](docs/api.md) · [Database setup](docs/database.md) ·
[Build and test](docs/development.md) · [Benchmarks](docs/memory-benchmark.md)

CrawlSight is released under the [MIT license](LICENSE).
[Third-party notices](docs/third-party.md)
