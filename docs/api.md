# Local HTTP API

Build the JAR and start the API explicitly from the repository root.

```sh
mvn -f backend/pom.xml package
java -jar backend/target/crawl-sight-0.3.0.jar serve
curl -i http://127.0.0.1:8080/api/v1/status
```

The API listens on IPv4 loopback. Use `serve <port>` to select a port or
`serve 0` to let the OS reserve an available port. The command prints the
actual address. Stop it with Ctrl+C. Inspection, crawling, and comparison
remain command-line operations, and `view` launches the local report viewer.

## Available endpoint

`GET /api/v1/status` returns HTTP 200 and the following JSON payload.

```json
{"service":"CrawlSight","status":"ok","apiVersion":1}
```

API errors use the HTTP status and a JSON object with a machine-readable
`code` and a human-readable `message`. Clients can branch on the status
and code. For example, an unknown endpoint returns HTTP 404.

```json
{"code":"NOT_FOUND","message":"No endpoint matches this request."}
```

## Planned crawl-job contracts

Phase 1 exposes the status endpoint. The contracts below apply when the
job and crawler endpoints are introduced.

| Scenario | Contract |
| --- | --- |
| Crawl accepted | Return HTTP 202 with the job ID. |
| Queue full | Return HTTP 429. |
| Invalid crawl configuration | Return HTTP 400. |
| Prohibited destination | Reject the crawl without connecting to that destination. |
| Unknown job ID | Return HTTP 404. |
| Report requested before completion | Return HTTP 409. |
| Queued job cancelled | Remove it from the queue and mark it cancelled. |
| Running job cancelled | Request cooperative termination. |
| Cancellation races with completion | An atomic transition determines the final state. |
| Job timeout | Stop execution and record a timeout reason. |
| Retention limit reached | Evict eligible terminal jobs. |
| Server shutdown | Stop accepting jobs and terminate workers gracefully. |
