# Development and testing

Use a JDK (Java 21 or newer), Maven and Node.js 24. From the repository root, run

```sh
mvn -f backend/pom.xml clean package
java -jar backend/target/crawl-sight-1.0.0.jar serve
```

Maven installs the dashboard dependencies and builds the frontend. You do not
need to start Vite. Open [the packaged dashboard](http://127.0.0.1:8080/dashboard/).

## Backend layout

The Java packages separate crawling, HTTP, HTML inspection, shared models,
analysis rules, and CSV export. Broken-link and hreflang findings implement
`SeoFinding`, whose key identifies the issue independently of the current
HTTP status or reciprocity outcome. To add a rule, implement `SeoRule` and
register it as a Spring component. The engine gives rules read-only page
observations after the crawl and displays new findings in the terminal.
Rules with exports can supply a dedicated CSV format. To confirm that a
finding disappeared, register a `ResolutionVerifier` for its rule ID. It receives
the original finding's evidence and the later crawl's page observations.
A missing verifier leaves the earlier finding unverified.

CrawlSight runs locally. Public use with untrusted URLs requires destination
controls and network egress restrictions. Pacing coordination currently works
within one process.

## Automated builds

GitHub Actions runs Maven `verify` on Java 21 for pushes to `main` and pull
requests targeting `main`. Locally, run `mvn -f backend/pom.xml clean verify`
to run the unit tests and launch the packaged JAR against a localhost fixture.
With Docker running, add `-Dcrawlsight.test.postgres=true` to include the
PostgreSQL Testcontainers suite, as CI does.

Maven’s `verify` phase generates the JaCoCo report at
`backend/target/site/jacoco/index.html`. Each successful CI run publishes a
`backend-coverage` artifact. See the [pre-engine coverage baseline](coverage-baseline.md)
for line and branch coverage by package.

For scale measurements, see the [local memory benchmark](memory-benchmark.md).

## Local HTTP API

Start the loopback-only API from the repo root once the JAR is built.

```sh
java -jar backend/target/crawl-sight-1.0.0.jar serve
```

Check the running server from another terminal.

```sh
curl -sS http://127.0.0.1:8080/api/v1/status
```

The API supports crawl jobs with live progress and cancellation, audit report
retrieval, local report comparison, and a catalogue of registered SEO rules.
See the [API documentation](api.md) for examples, configurable crawl budgets,
advanced URL filtering, opt-in XML sitemap discovery and auditing, and error codes.

Use `serve --postgres` to persist crawl jobs and reports across restarts.
PostgreSQL mode also exposes website history, saved-report comparisons, and
audit summaries, with configurable retention and storage quotas.
See the [local PostgreSQL setup](database.md).


## Dashboard development

Maven builds the React workspace with npm and packages it in the executable JAR.
Start the API with the command above and open `http://127.0.0.1:8080/dashboard/`
to see the live connection status. For PostgreSQL capabilities, start with
`serve --postgres` using the database setup guide.

The overview shows recent crawl activity and coverage from the latest available
audit. PostgreSQL mode adds saved website summaries and comparisons by audit
ID. Temporary mode keeps recent reports in memory and supports uploaded-report
comparisons. The comparison view explains its four outcomes and warns when
the audits used different budgets or observed different coverage.

From `dashboard/`, run `npm run typecheck` and `npm test` for the frontend
checks. With the packaged JAR built, run `npx playwright install chromium`
and `npm run test:e2e` to test the dashboard from the same origin as the API.
Keep Docker running for the browser test that starts a disposable PostgreSQL
database and verifies audit history across an API restart.

## Release versions

Keep the Maven project version and the dashboard package and lockfile versions
in sync. The packaged crawler reads its User-Agent version from the JAR manifest.
The sidebar reads the dashboard package version. Running from loose Java classes
can show `dev` because there is no packaged manifest.

Check the [third-party notices](third-party.md) when updating dependencies.
