# Local PostgreSQL setup

The database is opt-in. Run the following from the repository root. Set a
local password first. The example prompts for one without echoing it.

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
java -jar backend/target/crawl-sight-0.5.0.jar serve --postgres
```

Compose supports `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PORT` overrides.
Update the JDBC URL and username to match your settings. An existing
PostgreSQL instance works with the same `SPRING_DATASOURCE_*` variables.
Give the configured database user permission to create schema objects.

Flyway applies migrations at startup. Hibernate validates the resulting
schema. Version 1 creates the job metadata table. Version 2 adds websites,
origins, configuration snapshots, and report storage. Version 3 adds indexes
for job listing and interrupted-job recovery. Migration V4 adds an index on
job finish time and ID for batched retention cleanup.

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
takes a PostgreSQL advisory lock and marks leftover queued and running jobs
as failed with an interrupted-by-restart reason. Submit a new crawl to retry.
Recovery never replays a prior outbound request.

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
