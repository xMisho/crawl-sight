# Large-crawl benchmark

## v0.8.0 phase 1

Build the current JAR, then run the benchmark with Python 3 and a JDK
containing `java` and `jstat`.

```sh
mvn -f backend/pom.xml clean package
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.7.0.jar --repeats 1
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
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.7.0.jar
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
