# Local PostgreSQL setup

The default server keeps reports in memory. Switching to PostgreSQL does not
import temporary jobs. Save any reports you need before stopping the server.

## Use the downloaded JAR

Create an empty database and a user that can create tables in it. CrawlSight
applies its migrations on startup. For an existing installation, back up the
database first. Run one CrawlSight server per database.

In a macOS or Linux terminal, open the folder containing the JAR. Adjust the
connection details below for your database. The password prompt hides your input.

```sh
export SPRING_DATASOURCE_URL='jdbc:postgresql://127.0.0.1:5432/crawlsight'
export SPRING_DATASOURCE_USERNAME=crawlsight
printf 'PostgreSQL password: '
stty -echo
IFS= read -r SPRING_DATASOURCE_PASSWORD
stty echo
printf '\n'
export SPRING_DATASOURCE_PASSWORD
java -jar crawl-sight-1.0.0.jar serve --postgres
```

Open [the dashboard](http://127.0.0.1:8080/dashboard/) and check that the
storage indicator says **PostgreSQL**. If it says **Temporary**, check the
port and the command you used to start the server.

## Use Docker Compose from a source checkout

Start Docker and run these commands from the repository root. This example
builds the application locally using the [development tools](development.md).

```sh
printf 'PostgreSQL password: '
stty -echo
IFS= read -r POSTGRES_PASSWORD
stty echo
printf '\n'
export POSTGRES_PASSWORD
docker compose up -d --wait postgres

export SPRING_DATASOURCE_URL='jdbc:postgresql://127.0.0.1:5432/crawlsight'
export SPRING_DATASOURCE_USERNAME=crawlsight
export SPRING_DATASOURCE_PASSWORD="$POSTGRES_PASSWORD"
mvn -f backend/pom.xml package
java -jar backend/target/crawl-sight-1.0.0.jar serve --postgres
```

Compose supports `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PORT` overrides.
Update the JDBC URL and username to match your settings. An existing
PostgreSQL instance works with the same `SPRING_DATASOURCE_*` variables.
Give the configured database user permission to create schema objects.

Flyway applies migrations at startup. Hibernate validates the resulting
schema. Version 1 creates the job metadata table. Version 2 adds websites,
origins, configuration snapshots, and report storage. Version 3 adds indexes
for job listing and interrupted-job recovery. Migration V4 adds an index on
job finish time and ID for batched retention cleanup. Migration V5 adds persistent crawl schedules and enforces a single active job per schedule. Migration V6 preserves scheduled-job recovery after schedule deletion.

Standard `serve [port]` and the standalone inspection, crawl, compare, and
viewer commands work without a database. Stop the local database with
`docker compose down`. The named volume retains its data.

## Persistent crawl jobs

PostgreSQL mode saves jobs and their effective crawl limits when admitted. It
records the running transition, terminal state, and timestamps. Live progress
is written at most once per second during execution and the terminal snapshot
includes the final counters. The job UUID is also the
report key. The completion transaction writes both records together. A failed
write causes the live job to fail.

Origins are keyed by scheme, lowercase host, and effective port. Each new
origin initially receives its own website record. The schema supports grouping
origins under a website when website management is added.

Retrieve jobs and reports by ID after restart. The job list returns the 100
most recently submitted jobs in PostgreSQL mode. Failed and interrupted jobs
have no report. Terminal writes retry in the background after transient
database failures. Archived jobs and reports remain in PostgreSQL until
removed and do not count against the in-memory report retention budget.

Run one CrawlSight API process per PostgreSQL database. On startup the API
takes a PostgreSQL advisory lock. It marks interrupted running jobs and
leftover manual queued jobs as failed. Scheduled jobs that were durably queued
and had never transitioned to running are eligible for dispatch after restart.
The server revalidates the destination before starting recovered jobs.

Once a job claims completion, cancellation returns the current running snapshot
while PostgreSQL saves the report. The crawl deadline governs the crawl up to
that claim. The transaction then determines whether the job completes or fails.
Other jobs can continue while the write is in flight.

Run the PostgreSQL integration test with Docker running using
`mvn -f backend/pom.xml -Dcrawlsight.test.postgres=true verify`. GitHub Actions
enables it on every backend build.

The API checks its PostgreSQL advisory lock every second. If ownership is lost
or cannot be verified, crawl admission returns HTTP 503 and active execution
is stopped. Restart the API to acquire a new lock. Admission and report
transactions also check ownership and coordinate with restart recovery.

## Durable storage limits

PostgreSQL mode defaults to 30 days of terminal job retention, at most 10,000
job rows and 1,000 saved reports, and at most 512 MiB of saved report payloads.
Override these defaults with `CRAWLSIGHT_STORAGE_RETENTION_DAYS`,
`CRAWLSIGHT_STORAGE_MAX_JOBS`, `CRAWLSIGHT_STORAGE_MAX_REPORTS`, and
`CRAWLSIGHT_STORAGE_MAX_REPORT_BYTES`. Values are positive integers. The byte
limit counts JSON payloads and excludes PostgreSQL metadata, indexes, and WAL.

The server sweeps up to 250 expired terminal jobs per minute and removes their
reports in the same transaction. Active jobs are excluded. Admission returns
HTTP 507 when the job quota is full. When completion would exceed either report
quota, the job fails with a storage quota reason and no report is committed.
Reaching a quota does not evict unexpired audits.

To delete an audit explicitly, use `DELETE /api/v1/history/reports/{jobId}`.
The operation removes the completed job and its report together and returns
HTTP 204. Missing reports return HTTP 404. After deletion or expiry, origins
and websites with no remaining jobs are removed.

The API returns HTTP 503 for unavailable database reads and admissions. After
execution ownership is lost, restart the server to resume crawling. Lifecycle
writes, report storage, and deletion are fenced against a previous owner.

## Scheduled crawls

Scheduling runs in PostgreSQL mode. Manage schedules from **Schedules** in the
dashboard or through the [schedule management API](api.md#schedule-management).

Daily and weekly schedules use fixed 24-hour and seven-day intervals. Custom
intervals range from 15 minutes to 30 days. Execution timestamps are stored as
UTC instants. The dispatcher coalesces missed runs into one eligible crawl
and advances to the first scheduled instant strictly after admission.

The occurrence claim, queued job and next-run timestamp commit together.
The automatic occurrence watermark prevents readmission after an already
admitted occurrence is selected again, including after its job is deleted.
The scheduler orders eligible schedules by when they are next eligible to run.
Queue saturation, quota pressure and origin contention defer admission. Destination
validation runs before dispatch and again when recovering an undispatched
scheduled job. Transient recovery validation failures back off from 15 seconds
up to four minutes and fail visibly after five attempts. A permanently
rejected destination fails without a crawl connection. A durably queued job
can be cancelled before dispatch. Pausing, editing or deleting a schedule
leaves previously admitted jobs eligible to run.

## Automated regressions

Migration V7 records a regression task in the same transaction that saves
each scheduled crawl report. An independent PostgreSQL worker claims tasks
and compares audits without holding a transaction during analysis. Expired
claims are eligible again after two minutes. A claim token prevents an older
worker from replacing a result after another worker takes over.

The baseline is the latest earlier completed audit from the same schedule
with a retained report, matching destination URL, report schema, page budget,
request delay, discovery limit, and pending queue limit. A missing comparable
audit produces `NO_BASELINE`. If a chosen baseline is deleted during analysis,
the worker retries selection against the remaining reports.

The comparison preserves New, Still present, Resolved, and Unverified. A New
finding counts as a confirmed regression only when the rule can verify from
baseline evidence that the problem was absent then. For other New findings,
the regression remains inconclusive. A compressed result retains the
comparison and both evidence snapshots, including after a baseline is
deleted. Removing the current audit also removes its regression record.


## Monitoring resource limits

Migration V9 bounds retained notifications, regression evidence, and recovery
attempts. The Spring Boot properties below can be supplied as JVM system
properties before `-jar`.

| Property under `crawlsight.monitoring` | Default |
| --- | --- |
| `notification-days` | 30 days |
| `notification-count` | 10,000 notifications |
| `notification-bytes` | 33,554,432 bytes |
| `evidence-bytes` | 268,435,456 aggregate compressed bytes |
| `compressed-bytes` | 16,777,216 bytes per comparison |
| `decompressed-bytes` | 33,554,432 bytes per comparison |
| `analysis-attempts` | 5 attempts |

Notification retention removes the oldest records first. Persistent occurrence
watermarks and job or comparison state transitions prevent retries from
recreating pruned alerts. Notification payloads contain a bounded preview.
Evidence detail is limited to two concurrent requests. Lists contain summaries
and omit the full evidence payload. A comparison that exceeds an evidence budget
retains its counts and confirmed regression alert, with an explicit reason why
full evidence is unavailable. These are application payload budgets. PostgreSQL
disk usage and JVM heap also include indexes, runtime objects, and overhead.

An origin can have one active crawl at a time. Manual admissions return HTTP
429 under origin contention. Automatic schedules defer and remain eligible.
Regression workers retry expired claims up to the configured attempt limit and
surface a failed state when it is exhausted. An unavailable PostgreSQL server
cannot persist alerts while it is down. Recovery resumes from committed jobs,
claims, and notification state.

### Report size failures

Migration V12 adds a nullable `crawl_jobs.error_code` and includes it in
scheduled failure notifications. A job that exceeds the 8 MiB serialization
limit retains its failed state and `REPORT_SIZE_LIMIT_EXCEEDED` code across
restarts, with no corresponding `audit_reports` row. The migration leaves
historical failures unchanged because a generic reason cannot identify the
underlying error reliably.
