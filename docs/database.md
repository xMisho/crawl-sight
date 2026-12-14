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
java -jar backend/target/crawl-sight-0.4.0.jar serve --postgres
```

Compose supports `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PORT` overrides.
Update the JDBC URL and username to match your settings. An existing
PostgreSQL instance works with the same `SPRING_DATASOURCE_*` variables.
Give the configured database user permission to create schema objects.

Flyway applies migrations at startup. Hibernate validates the resulting
schema. Version 1 creates the job metadata table. Version 2 adds websites,
origins, configuration snapshots, and report storage.

Standard `serve [port]` and the standalone inspection, crawl, compare, and
viewer commands work without a database. Stop the local database with
`docker compose down`. The named volume retains its data.

## Completed crawl history

PostgreSQL mode archives completed jobs with their origin, effective crawl limits,
final progress counters, and versioned JSON report. The job UUID is also the
report key. The completion transaction writes both records together. A failed
write causes the live job to fail.

Origins are keyed by scheme, lowercase host, and effective port. Each new
origin initially receives its own website record. The schema supports grouping
origins under a website when website management is added.

Keep the job ID to retrieve a completed job and its report after a restart using
`GET /api/v1/jobs/{id}` and `GET /api/v1/jobs/{id}/report`. The job list still shows
the current process's retained jobs. Queued, running, failed, cancelled and
timed-out jobs remain in memory. Archived reports remain in PostgreSQL until
removed and do not count against the in-memory report retention budget.
