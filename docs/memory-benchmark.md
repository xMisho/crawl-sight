# Large-crawl memory benchmark

This benchmark uses a synthetic localhost site to compare small and
near-discovery-limit crawls with and without JSON export. It measures the
current in-memory implementation on a repeatable link graph.

## Reproduce

Build the JAR, then run the benchmark with Python 3 and a local JDK containing
`java` and `jstat`. The script also uses `ps` to sample the launched Java process.

```sh
mvn -f backend/pom.xml clean package
python3 tools/benchmark_crawl.py backend/target/crawl-sight-0.1.0-SNAPSHOT.jar
```

Use `--java` and `--jstat` to select executables from the same JDK. The defaults
are 250 and 9,950 pages with two trials per combination. The script prints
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
