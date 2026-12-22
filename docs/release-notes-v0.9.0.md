# CrawlSight v0.9.0

CrawlSight now takes an audit from the first finding through a prioritized fix, a client report and a follow-up check. The release builds on the existing 52 SEO rules.

## From findings to fixes

- **Action Plan** groups findings by rule and counts distinct affected URLs. P1 through P4 express remediation priority separately from the original severity. Each issue explains its priority and links to recorded evidence.
- **Recommendations** include corrective steps, caveats and verification instructions. Unverified checks prompt investigation. A missing canonical starts at P3 because unique pages may need no change. Conflicting declarations remain P2.
- **Professional Report** combines coverage, technical status, limitations and a prioritized roadmap. Add optional client and website names before printing or downloading. Names last only while the audit remains open.

## Sharing an audit

Open **Exports** in a current or saved audit to generate files locally in the browser.

| Format | Best use |
| --- | --- |
| PDF | Client review with an executive summary, technical analysis and remediation roadmap |
| XLSX | Investigation across ten worksheets with full recorded URL lists and continuation rows for unusually long cells |
| CSV | Importing one dataset at a time, with protection against spreadsheet formulas |
| JSON | Reusing priorities, structured recommendations and URL evidence |

Use **Download JSON report** for the original schema-v1 file accepted by Compare. The enriched JSON export serves a different purpose. Compare can also export filtered changes in CSV and JSON. Review sensitive URLs before sharing.

## Following up

PostgreSQL website history shows up to eight completed audits in an inclusive UTC date range. Filter by priority, inspect recurring rules, review HTTP errors and indexability, or open any audit behind a chart. Comparison distinguishes verified fixes, persistent findings, new observations and unverified checks. An earlier unverified check alone cannot establish a fix or persistence.

Temporary mode supports live audits, exports and comparisons of uploaded reports. Persistent history, scheduling and monitoring require PostgreSQL.

## Running and upgrading

Use Java 21 or newer. The executable includes the dashboard and standalone viewer.

```sh
java -jar crawl-sight-0.9.0.jar serve
```

Open [the dashboard](http://127.0.0.1:8080/dashboard/). Existing PostgreSQL installations can retain their connection settings and start with `serve --postgres`. This release adds no database migration. API v1 and schema-v1 audit files remain supported. Historical audits use saved evidence with the current priority policy and recommendation wording.

## Limits to keep in mind

- Stored reports remain capped at 8 MiB. Dense link graphs can reach observation limits even when every page is fetched. Check the coverage warnings before interpreting trends.
- The professional report previews up to three URLs per issue. Use the affected URL dataset for complete recorded lists. Tabular exports have a 100,000-row budget. CSV and enriched JSON have a 32 MiB limit, as does uncompressed Excel row XML.
- PDF client and website names containing non-Latin scripts depend on locally installed fonts and are rendered as images. They cannot be searched as text. Check the PDF before sharing.

See the [dashboard guide](../README.md), [API reference](api.md), [PostgreSQL setup](database.md) and [performance measurements](memory-benchmark.md).
