# Large-crawl benchmark

## v0.8.0 phase 1

Build the current JAR, then run the benchmark with Python 3 and a JDK
containing `java` and `jstat`.

```sh
mvn -f backend/pom.xml clean package
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.8.0.jar --repeats 1
```

The script starts a controlled HTTP fixture on loopback for each size. Every
100th page lacks a title. Each JSON trial verifies that all requested URLs were
fetched successfully and that the missing-title findings match the exact
expected URLs. The script also runs a no-export trial for each size. It samples
heap usage and RSS about every 100 ms. See the historical methodology below.

### Results

Measured on 17 December 2026 with one trial per size and export mode. The
reference is the published v0.7.0 JAR. The candidate is the v0.8.0 phase 1
crawler. All trials completed at full coverage with zero fetch errors and no
frontier truncation.

| URLs | Baseline elapsed (s) | Candidate elapsed (s) | Baseline peak heap (MiB) | Candidate peak heap (MiB) | Candidate peak RSS (MiB) | JSON (MiB) | Missing titles verified |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 1.62 | 1.42 | 43.00 | 43.54 | 201.69 | 0.12 | 1 |
| 500 | 2.48 | 2.16 | 56.68 | 51.38 | 186.59 | 0.61 | 5 |
| 1000 | 3.91 | 3.15 | 49.28 | 57.83 | 221.17 | 1.22 | 10 |
| 5000 | 11.10 | 11.24 | 62.56 | 62.75 | 212.58 | 6.18 | 50 |
| 10000 | 21.33 | 21.33 | 84.23 | 78.22 | 255.39 | 12.38 | 100 |

The 1,000-URL fixture produced a report below the API's 8 MiB report cap. The
10,000-URL fixture exceeded it. The API ceiling remains opt-in up to 1,000
pages with a default ceiling of 50. A report from a denser site can exceed
the cap sooner. This benchmark uses the CLI at 1 ms pacing and does not
predict production job duration. Samples include JVM and report overhead,
and one trial per mode cannot establish a throughput or memory improvement.

## 1,000-page API completion check

The phase 2 candidate used the same 1,000-page fixture, with a test-only
approval for its exact loopback origin, the Large preset, a 100 ms request
delay, and a 240-second job timeout. The job reached `COMPLETED` in 106.7
seconds including polling. The report endpoint returned 1,281,673 bytes and
recorded 1,000 successful fetches, no frontier truncation, and all 10 seeded
missing-title findings. This run checked the packaged API path in temporary
storage mode. PostgreSQL persistence and recovery are covered separately by
integration tests.

## v0.8.0 phase 4

The advanced engine completed the same 1,000- and 10,000-URL controlled
fixtures on 19 December 2026. Each test ran once per export mode. The table
shows the runs with JSON export. Both reached full coverage and verified all
seeded missing-title findings.

| URLs | Elapsed (s) | Peak sampled heap (MiB) | Peak sampled RSS (MiB) | JSON (MiB) | Missing titles verified |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 3.36 | 49.86 | 199.78 | 2.71 | 10 |
| 10,000 | 20.14 | 117.76 | 276.67 | 27.27 | 100 |

Reports are larger because they store compact page metrics and additional
findings. The 1,000-page fixture remains below the 8 MiB API report cap.
The 10,000-page run remains a CLI benchmark. These are synthetic fixtures
at 1 ms pacing and do not establish a production throughput limit.

## Historical benchmark

This benchmark uses a synthetic localhost site to compare small and
near-discovery-limit crawls with and without JSON export. It measures the
current in-memory implementation on a repeatable link graph.

## Reproduce

Build the JAR, then run the benchmark with Python 3 and a local JDK containing
`java` and `jstat`. The script also uses `ps` to sample the launched Java process.

```sh
mvn -f backend/pom.xml clean package
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.8.0.jar
```

Use `--java` and `--jstat` to select executables from the same JDK. For the historical run, the sizes
were 250 and 9,950 pages with two trials per combination. The script prints
CSV measurements to standard output and deletes the temporary JSON reports
when each trial ends.

## Workload

The large fixture starts with 1,980 queued links and visits 9,950 distinct
pages. CrawlSight uses its default discovery and queue caps of 10,000 and
2,000, with a page limit equal to the fixture size and a 1 ms request delay.
Each page has a title, description, headings, body text, and internal links.
The fixture serves successful HTML without hreflang or other audit findings.

Each trial runs in a fresh JVM with G1 GC, a 64 MiB initial heap, a 512 MiB
heap limit, and four reported processors. Heap figures are the highest
sampled sum of Eden, survivor, and old-generation usage from `jstat`. RSS is
the highest sampled process resident memory from `ps`. Both are sampled
about every 100 ms, so shorter spikes may fall between samples. Elapsed
time includes JVM startup, crawling, analysis, and export when enabled.

## Results

Measured on 10 December 2026 using macOS 27.0.1 (arm64), Homebrew OpenJDK
26.0.2.1, and CrawlSight at commit `0f70779`. All eight trials visited the
requested pages with zero fetch errors and no discovery truncation.

| Pages | JSON export | Elapsed (s) | Sampled peak heap (MiB) | Sampled peak RSS (MiB) | JSON size (MiB) |
| ---: | --- | ---: | ---: | ---: | ---: |
| 250 | No | 1.49–1.50 | 56.93–57.05 | 219.83–224.22 | — |
| 250 | Yes | 1.62 | 52.05–53.07 | 235.44–238.64 | 0.16 |
| 9,950 | No | 19.42–19.52 | 80.09–88.30 | 244.59–248.56 | — |
| 9,950 | Yes | 19.56–19.69 | 80.69–85.32 | 250.92–257.83 | 6.53 |

The 9,950-page runs stayed below 89 MiB of sampled heap and 258 MiB of
sampled RSS. JSON produced a 6.53 MiB report. The two JSON trials used
more RSS than either trial without export, while peak-heap ranges
overlapped. This benchmark measures total process peaks and does not
isolate retained crawl data from allocation churn or serializer memory.

These results do not justify adding persistence for the current crawl
caps on this fixture. Dense link graphs, larger metadata, and many
findings can increase retained data and JSON output size. Use a richer
fixture or a heap profile before generalizing to those workloads.

### Phase 5 architecture sample

A single local 1,000-page fixture run with JSON export completed in 4.36 seconds. The sampled
peak heap was 62.02 MiB, sampled peak RSS was 221.92 MiB, and the report was 4,162,808 bytes
(3.97 MiB). The benchmark verified all 1,000 fetched pages and the ten expected missing-title
findings. The graph can truncate on dense sites even when the crawl itself completes, so report
consumers should check `architecture.truncated` separately from crawl coverage.

## Phase 6 dashboard and dense crawls

The local fixture repeats a product menu on each page in addition to its normal
links. Run these commands from the repository root with a packaged JAR.

```sh
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.8.0.jar --sizes 500 1000 --menu-links 120 --repeats 2
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.8.0.jar --sizes 1000 --menu-links 160 --repeats 1
```

These are controlled CLI JSON export runs on JDK 25, with 100% page coverage.
They do not measure production throughput, concurrent workers or database latency.

| Pages | Menu links | Seconds | Sampled heap peak (MiB) | RSS peak (MiB) | Report bytes |
|---:|---:|---:|---:|---:|---:|
| 500 | 120 | 2.49 / 2.50 | 65.87 / 66.22 | 211.92 / 215.09 | 4,731,961 |
| 1,000 | 120 | 3.45 / 3.37 | 69.46 / 71.28 | 216.80 / 232.09 | 8,322,232 |
| 1,000 | 160 | 3.57 | 83.58 | 234.14 | 9,713,399 |

The CLI can write a file larger than the API allows. The last fixture exceeds
the 8 MiB limit. The 120-link fixture has only 66,376 bytes to spare.
Repeated links in page observations still consume space after the graph hits
its edge limit. Reduce the page budget or narrow scope on dense sites.

Keep the 8 MiB per-report cap. At 8,322,232 bytes per report, the 24 MiB
temporary retention budget fits three reports and the default PostgreSQL
512 MiB payload quota fits 64. Raising the cap to 12 MiB would allow just two
and 42 maximum-size reports respectively. Those counts exclude indexes, WAL,
database row overhead, separate regression evidence, in-flight copies, parsed
graphs and comparison objects. The PostgreSQL estimates are quota arithmetic,
not measurements of physical database size.

### Architecture paging

ArchitectureResourceTest builds a 7,219,208-byte sample with 1,000 pages,
128 links per page and 4,000 edges. One local run measured 83.8 ms for ten
full JSON tree reads and 29.4 ms for ten warm eight-edge page requests inside
the resource class. This diagnostic excludes transport, storage reads and
response serialization. There is no timing assertion. The server still reads
and hashes the stored bytes for each request, checks availability, and caches
one parsed graph per JVM. Switching reports displaces that graph. A cache miss
uses a JSON pointer to skip unrelated sections.

The browser shares a validated report between overview, audit and saved
comparison views for 60 seconds. URL and sitemap searches run locally on that
initial report. Architecture edge queries filter, order and page on the server.
The packaged browser test uses 10,000 synthetic coverage entries, checks that
only 15 table rows mount, and verifies that changing sections does not download
the report again. Legacy reports leave missing sections unavailable.

### Packaged report limit and concurrent reads

Run `npm run test:e2e -- --grep oversize` in `dashboard/` after packaging the
backend with test classes. The tests use a loopback-only fixture, Chromium
and a disposable PostgreSQL 17 database. Each fixture page contains a
480,000-character H1 so the real serializer reaches the cap in a short crawl.

A 19-page job must fail with `REPORT_SIZE_LIMIT_EXCEEDED`. The tests check
the job snapshot, HTTP 409 responses, absence of saved history, and recovery
with a 17-page job. They restart the application over the same database and
check the failure again. A separate scheduled run checks the notification.

The successful control produced 8,224,438 bytes locally. A burst submits 32
one-edge page requests against that report, alternating job and history URLs
in PostgreSQL mode. Responses are checked for correct page contents or
HTTP 429 with a retry delay. Status polling and subsequent reads must succeed.
A separate admission test holds two slots, checks rejection, simulates an
exception and verifies slot reuse. The limit applies to simultaneous graph
requests, not total successes in a burst. It bounds concurrent storage reads
and serialization, without establishing a ceiling for total JVM memory.

## v0.9.0 validation · dense crawl and reliability

On December 22, 2026, the local development build based on `b8d60e7` was
tested with the Phase 6 changes. The benchmarked development JAR used the 0.8.0
filename. Reproduce the workload with the following command.

```sh
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.9.0.jar --sizes 1000 --menu-links 100 --repeats 3
```

The measurements came from one trial followed by two additional trials.
The fixture adds 100 repeated product links per page. Each run used a fresh
JVM, G1, 64 MiB initial and 512 MiB maximum heap, four reported processors
and 1 ms CLI pacing. Heap and RSS are sampled peaks at roughly 100 ms intervals.

| JSON | Trial | Seconds | Heap MiB | RSS MiB |
| --- | ---: | ---: | ---: | ---: |
| Off | 1 | 3.23 | 64.91 | 241.06 |
| Off | 2 | 3.23 | 63.59 | 248.38 |
| Off | 3 | 3.26 | 64.09 | 246.97 |
| On | 1 | 3.35 | 66.11 | 236.73 |
| On | 2 | 3.44 | 79.60 | 242.73 |
| On | 3 | 3.45 | 74.22 | 242.16 |

All six trials attempted 1,000 URLs without fetch failures or unvisited URLs.
Each JSON run produced 7,625,386 bytes and verified all ten seeded missing
titles. Full URL coverage does not imply complete link evidence under the
graph limits. These local CLI samples exclude browser memory and PostgreSQL.
They cannot predict production performance or establish a memory improvement.

The packaged browser suite also submitted 32 concurrent mixed architecture
and Action Plan requests against an 8,224,438-byte stored report. The first
burst returned three successful responses in temporary mode and two in
PostgreSQL mode. The other requests returned HTTP 429 with Retry-After set
to one second. Both routes recovered. Counts depend on scheduling because
the two slots limit simultaneous handling, not total successes per burst.
The oversize fixture failed with REPORT_SIZE_LIMIT_EXCEEDED and no partial
report. The PostgreSQL test repeated that check after a restart.

In a targeted rerun of the temporary-mode export test, cancelling the XLSX
worker produced no download. A fresh export completed in 128 ms and produced
a 25,875-byte workbook. The repetitive data compresses unusually well.
Reassembling the continuation cells reproduced all 17 headings of 480,000
characters each. The metadata CSV (8,161,240 bytes, 84 ms) and enriched JSON
(8,211,552 bytes, 80 ms) also contained all headings. These one-off timings
include browser automation and local file reads. The running catalog crawl
reached CANCELLED within 37 ms of the confirmation action in one observation.
Report, architecture and Action Plan reads returned HTTP 409.

The original test counted only long text fragments and missed two characters
per heading. The final test reconstructs the complete worksheet values. A CSV
selector was also narrowed to its exact combobox name. The other 34 browser
tests passed in the full run and the corrected export scenario passed separately.
The final v0.9.0 candidate then passed all 35 packaged browser tests in a
single run. A separate Chromium smoke test completed a one-page audit of
https://example.com/ through the dashboard in temporary mode.
