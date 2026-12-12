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
schema. Version 1 creates the job metadata table. The API job service still
keeps live jobs and audit reports in memory. Durable job history will use this
foundation in a later phase.

Standard `serve [port]` and the standalone inspection, crawl, compare, and
viewer commands work without a database. Stop the local database with
`docker compose down`. The named volume retains its data.
