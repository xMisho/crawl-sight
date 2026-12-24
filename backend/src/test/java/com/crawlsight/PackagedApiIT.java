package com.crawlsight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

class PackagedApiIT {
    private static final Pattern ADDRESS =
            Pattern.compile("CrawlSight API: (http://127\\.0\\.0\\.1:[0-9]+)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path directory;

    @Test
    void servesStatusAndConsistentJsonErrorsFromThePackagedJar() throws Exception {
        Path log = directory.resolve("api.log");
        var command = launch(log, "0");
        command.environment().put("SERVER_ADDRESS", "192.0.2.1");
        Process server = command.start();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            URI origin = awaitAddress(server, log);
            URI statusUrl = origin.resolve("/api/v1/status");
            var status = send(client, HttpRequest.newBuilder(statusUrl).GET());
            assertEquals(200, status.statusCode());
            assertJson(status);
            var body = JSON.readTree(status.body());
            assertEquals("CrawlSight", body.path("service").asString());
            assertEquals("ok", body.path("status").asString());
            assertEquals(1, body.path("apiVersion").asInt());
            assertEquals("memory", body.at("/capabilities/storageMode").asString());
            assertFalse(body.at("/capabilities/historicalAudits").asBoolean());
            assertError(
                    send(client, HttpRequest.newBuilder(origin.resolve("/api/v1/schedules")).GET()),
                    404,
                    "NOT_FOUND");
            assertError(
                    send(
                            client,
                            HttpRequest.newBuilder(origin.resolve("/api/v1/notifications")).GET()),
                    404,
                    "NOT_FOUND");

            var missing =
                    send(
                            client,
                            HttpRequest.newBuilder(origin.resolve("/api/v1/unknown"))
                                    .header("Accept", "text/html")
                                    .GET());
            assertError(missing, 404, "NOT_FOUND");

            var wrongMethod =
                    send(
                            client,
                            HttpRequest.newBuilder(statusUrl)
                                    .POST(HttpRequest.BodyPublishers.noBody()));
            assertError(wrongMethod, 405, "METHOD_NOT_ALLOWED");
            assertTrue(wrongMethod.headers().firstValue("Allow").orElse("").contains("GET"));

            var unacceptable =
                    send(
                            client,
                            HttpRequest.newBuilder(statusUrl).header("Accept", "text/html").GET());
            assertError(unacceptable, 406, "NOT_ACCEPTABLE");

            var foreignOrigin =
                    send(
                            client,
                            HttpRequest.newBuilder(statusUrl)
                                    .header("Origin", "https://outside.example")
                                    .POST(HttpRequest.BodyPublishers.noBody()));
            assertError(foreignOrigin, 403, "INVALID_ORIGIN");

            var sameOrigin =
                    send(
                            client,
                            HttpRequest.newBuilder(statusUrl)
                                    .header("Origin", origin.toString())
                                    .POST(HttpRequest.BodyPublishers.noBody()));
            assertError(sameOrigin, 405, "METHOD_NOT_ALLOWED");

            URI jobsUrl = origin.resolve("/api/v1/jobs");
            var prohibited =
                    send(
                            client,
                            HttpRequest.newBuilder(jobsUrl)
                                    .header("Origin", origin.toString())
                                    .header("Content-Type", "application/json")
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    "{\"url\":\"http://127.0.0.1:8080/\"}")));
            assertError(prohibited, 403, "DESTINATION_PROHIBITED");

            var invalid =
                    send(
                            client,
                            HttpRequest.newBuilder(jobsUrl)
                                    .header("Content-Type", "application/json")
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    "{\"url\":\"https://example.com/\",\"maxPages\":51}")));
            assertError(invalid, 400, "INVALID_CRAWL_CONFIGURATION");
            String oversized = "{\"url\":\"https://example.com/\"}" + " ".repeat(16 * 1024);
            var fixedLength =
                    send(
                            client,
                            HttpRequest.newBuilder(jobsUrl)
                                    .header("Content-Type", "application/json")
                                    .POST(HttpRequest.BodyPublishers.ofString(oversized)));
            assertError(fixedLength, 413, "REQUEST_BODY_TOO_LARGE");
            var chunked =
                    send(
                            client,
                            HttpRequest.newBuilder(jobsUrl)
                                    .header("Content-Type", "application/json")
                                    .POST(
                                            HttpRequest.BodyPublishers.ofInputStream(
                                                    () ->
                                                            new ByteArrayInputStream(
                                                                    oversized.getBytes(
                                                                            StandardCharsets
                                                                                    .UTF_8)))));
            assertError(chunked, 413, "REQUEST_BODY_TOO_LARGE");

            String invalidBody = "{\"url\":\"https://example.com/\",\"maxPages\":51}";
            var atLimit =
                    send(
                            client,
                            HttpRequest.newBuilder(jobsUrl)
                                    .header("Content-Type", "application/json")
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    invalidBody
                                                            + " "
                                                                    .repeat(
                                                                            16 * 1024
                                                                                    - invalidBody
                                                                                            .length()))));
            assertError(atLimit, 400, "INVALID_CRAWL_CONFIGURATION");

            var list = send(client, HttpRequest.newBuilder(jobsUrl).GET());
            assertEquals(200, list.statusCode());
            assertEquals(0, JSON.readTree(list.body()).size());

            assertEquals(
                    403,
                    rawStatus(
                            origin,
                            "Host: outside.example\r\nX-Forwarded-Host: " + origin.getAuthority()));
            assertEquals(
                    403,
                    rawStatus(
                            origin, "Host: 127.0.0.1:" + (origin.getPort() == 8080 ? 8081 : 8080)));
            assertEquals(400, rawStatus(origin, ""));
            assertEquals(400, rawStatus(origin, "Host: 127.0.0.1:bad"));

        } finally {
            server.destroy();
            if (!server.waitFor(10, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                assertTrue(server.waitFor(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void rejectsInvalidServerCommandBeforeStartingAListener() throws Exception {
        Path log = directory.resolve("invalid-port.log");
        Process server = launch(log, "65536").start();
        try {
            assertTrue(server.waitFor(10, TimeUnit.SECONDS));
            assertEquals(2, server.exitValue());
            String output = Files.readString(log);
            assertTrue(output.contains("serve [--postgres] [port]"), output);
            assertFalse(output.contains("CrawlSight API:"));
        } finally {
            if (server.isAlive()) server.destroyForcibly();
        }
    }

    @Test
    void comparesAuditReportsAndListsRegisteredRulesFromPackagedJar() throws Exception {
        Path log = directory.resolve("comparison-api.log");
        Process server = launch(log, "0").start();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            URI origin = awaitAddress(server, log);
            Path jar = Path.of(System.getProperty("crawlsight.jar"));
            Path samples = jar.getParent().getParent().getParent().resolve("demo/reports/full");
            var payload =
                    JSON.createObjectNode()
                            .set(
                                    "before",
                                    JSON.readTree(Files.readString(samples.resolve("before.json"))))
                            .set(
                                    "after",
                                    JSON.readTree(Files.readString(samples.resolve("after.json"))));
            String body = payload.toString() + " ".repeat(16 * 1024);
            URI compare = origin.resolve("/api/v1/compare");
            var result =
                    send(
                            client,
                            HttpRequest.newBuilder(compare)
                                    .header("Content-Type", "application/json")
                                    .header("Origin", origin.toString())
                                    .POST(HttpRequest.BodyPublishers.ofString(body)));
            assertEquals(200, result.statusCode(), result.body());
            var actual = JSON.readTree(result.body());
            var expected =
                    com.crawlsight.compare.CrawlComparison.standard()
                            .compare(payload.path("before"), payload.path("after"));
            assertEquals(JSON.valueToTree(expected), actual);
            assertEquals(21, actual.path("changes").size());

            var invalid =
                    send(
                            client,
                            HttpRequest.newBuilder(compare)
                                    .header("Content-Type", "application/json")
                                    .POST(
                                            HttpRequest.BodyPublishers.ofString(
                                                    "{\"before\":{\"schemaVersion\":2},\"after\":{}}")));
            assertError(invalid, 400, "INVALID_REPORT");
            var foreign =
                    send(
                            client,
                            HttpRequest.newBuilder(compare)
                                    .header("Content-Type", "application/json")
                                    .header("Origin", "https://outside.example")
                                    .POST(HttpRequest.BodyPublishers.ofString("{}")));
            assertError(foreign, 403, "INVALID_ORIGIN");

            assertEquals(
                    413,
                    rawStatus(
                            origin,
                            "POST /api/v1/compare",
                            "Host: "
                                    + origin.getAuthority()
                                    + "\r\nContent-Type: application/json\r\nContent-Length: "
                                    + (20 * 1024 * 1024 + 1)));

            var rules = send(client, HttpRequest.newBuilder(origin.resolve("/api/v1/rules")).GET());
            assertEquals(200, rules.statusCode(), rules.body());
            var catalogue = JSON.readTree(rules.body());
            assertEquals(52, catalogue.size());
            var ids = catalogue.values().stream().map(rule -> rule.path("id").asString()).toList();
            assertEquals(ids.stream().distinct().sorted().toList(), ids);
            assertEquals(
                    ids,
                    java.util.Arrays.stream(com.crawlsight.analysis.IssuePriority.Rule.values())
                            .map(Enum::name)
                            .sorted()
                            .toList());
            assertTrue(
                    catalogue.values().stream()
                            .anyMatch(
                                    rule ->
                                            rule.path("id")
                                                            .asString()
                                                            .equals("HREFLANG_TARGET_ERROR")
                                                    && rule.path("category")
                                                            .asString()
                                                            .equals("INTERNATIONAL_SEO")));
        } finally {
            server.destroy();
            if (!server.waitFor(10, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                assertTrue(server.waitFor(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(
            named = "crawlsight.test.postgres",
            matches = "true")
    void migratesAndRetainsTransactionalCrawlHistory() throws Exception {
        try (var postgres =
                new org.testcontainers.postgresql.PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            verifyPostgresHistory(postgres);
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(
            named = "crawlsight.test.postgres",
            matches = "true")
    void concurrentCompletionsCannotBothTakeTheLastReportSlot() throws Exception {
        try (var postgres =
                new org.testcontainers.postgresql.PostgreSQLContainer("postgres:17-alpine")) {
            postgres.start();
            var source =
                    new org.springframework.jdbc.datasource.DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            org.flywaydb.core.Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            var transactions =
                    new org.springframework.transaction.support.TransactionTemplate(
                            new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                                    source));
            var history =
                    new com.crawlsight.persistence.CrawlHistory(
                            jdbc,
                            transactions,
                            new com.crawlsight.persistence.CrawlHistory.StorageLimits(
                                    Duration.ofDays(30), 10, 2, 1024));
            byte[] report = "{}".getBytes(StandardCharsets.UTF_8);
            try (var lease = history.acquireExecutionLease()) {
                history.completeRunning(prepareCompletion(history), 1, report);
                var first = prepareCompletion(history);
                var second = prepareCompletion(history);

                try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                    var ready = new java.util.concurrent.CyclicBarrier(2);
                    var writes =
                            workers.invokeAll(
                                    java.util.List.of(first, second).stream()
                                            .map(
                                                    job ->
                                                            (java.util.concurrent.Callable<Boolean>)
                                                                    () -> {
                                                                        ready.await(
                                                                                5,
                                                                                TimeUnit.SECONDS);
                                                                        try {
                                                                            history.completeRunning(
                                                                                    job, 1, report);
                                                                            return true;
                                                                        } catch (
                                                                                com.crawlsight
                                                                                                .persistence
                                                                                                .CrawlHistory
                                                                                                .StorageQuotaExceeded
                                                                                        expected) {
                                                                            return false;
                                                                        }
                                                                    })
                                            .toList(),
                                    20,
                                    TimeUnit.SECONDS);
                    boolean firstWon = writes.get(0).get();
                    assertTrue(
                            firstWon != writes.get(1).get(),
                            "Exactly one completion should commit");
                    var winner = firstWon ? first : second;
                    var loser = firstWon ? second : first;
                    assertEquals(
                            2,
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM audit_reports", Integer.class));
                    assertEquals(winner.state(), history.find(winner.id()).orElseThrow().state());
                    assertTrue(history.report(winner.id()).isPresent());
                    assertEquals(
                            com.crawlsight.api.jobs.CrawlJob.State.RUNNING,
                            history.find(loser.id()).orElseThrow().state());
                    assertTrue(history.report(loser.id()).isEmpty());
                }
            }
        }
    }

    private static com.crawlsight.api.jobs.CrawlJob prepareCompletion(
            com.crawlsight.persistence.CrawlHistory history) {
        var job = completedJob();
        prepareCompletion(history, job);
        return job;
    }

    private static void prepareCompletion(
            com.crawlsight.persistence.CrawlHistory history, com.crawlsight.api.jobs.CrawlJob job) {
        var queued =
                new com.crawlsight.api.jobs.CrawlJob(
                        job.id(),
                        job.destination(),
                        com.crawlsight.api.jobs.CrawlJob.State.QUEUED,
                        job.submittedAt(),
                        null,
                        null,
                        null,
                        job.progress());
        var running =
                new com.crawlsight.api.jobs.CrawlJob(
                        job.id(),
                        job.destination(),
                        com.crawlsight.api.jobs.CrawlJob.State.RUNNING,
                        job.submittedAt(),
                        job.startedAt(),
                        null,
                        null,
                        job.progress());
        history.enqueue(queued, 1, 100, 1000, 250);
        assertTrue(history.update(running, queued.state()));
    }

    private void verifyPostgresHistory(org.testcontainers.postgresql.PostgreSQLContainer postgres)
            throws Exception {
        String url = postgres.getJdbcUrl();
        String user = postgres.getUsername();
        String password = postgres.getPassword();
        var source =
                new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        url, user, password);
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        var transactions =
                new org.springframework.transaction.support.TransactionTemplate(
                        new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                                source));
        var history = new com.crawlsight.persistence.CrawlHistory(jdbc, transactions);
        var first = completedJob();
        var second = completedJob();
        var interrupted =
                new com.crawlsight.api.jobs.CrawlJob(
                        java.util.UUID.randomUUID(),
                        first.destination(),
                        com.crawlsight.api.jobs.CrawlJob.State.QUEUED,
                        first.submittedAt(),
                        null,
                        null,
                        null,
                        first.progress());
        byte[] report = "{}".getBytes(StandardCharsets.UTF_8);
        for (int run = 0; run < 2; run++) {
            Path log = directory.resolve("postgres-" + run + ".log");
            var command = launch(log, "0");
            command.command().add(command.command().size() - 1, "--postgres");
            command.environment().put("SPRING_DATASOURCE_URL", url);
            command.environment().put("SPRING_DATASOURCE_USERNAME", user);
            command.environment().put("SPRING_DATASOURCE_PASSWORD", password);
            Process server = command.start();
            try (var client = HttpClient.newHttpClient()) {
                URI origin = awaitAddress(server, log);
                var status =
                        send(
                                client,
                                HttpRequest.newBuilder(origin.resolve("/api/v1/status")).GET());
                var capabilities = JSON.readTree(status.body()).path("capabilities");
                assertEquals("postgresql", capabilities.path("storageMode").asString());
                assertTrue(capabilities.path("historicalAudits").asBoolean());
                var schedules =
                        send(
                                client,
                                HttpRequest.newBuilder(origin.resolve("/api/v1/schedules")).GET());
                assertEquals(200, schedules.statusCode(), schedules.body());
                assertEquals(0, JSON.readTree(schedules.body()).path("items").size());
                var unread =
                        send(
                                client,
                                HttpRequest.newBuilder(
                                                origin.resolve(
                                                        "/api/v1/notifications/unread-count"))
                                        .GET());
                assertEquals(200, unread.statusCode(), unread.body());
                assertEquals(0, JSON.readTree(unread.body()).path("unreadCount").asInt());
                var read =
                        send(
                                client,
                                HttpRequest.newBuilder(
                                                origin.resolve("/api/v1/notifications/read-all"))
                                        .POST(HttpRequest.BodyPublishers.noBody()));
                assertEquals(200, read.statusCode(), read.body());
                assertEquals(0, JSON.readTree(read.body()).path("markedRead").asInt());
                var regressions =
                        send(
                                client,
                                HttpRequest.newBuilder(origin.resolve("/api/v1/regressions"))
                                        .GET());
                assertEquals(200, regressions.statusCode(), regressions.body());
                assertEquals(0, JSON.readTree(regressions.body()).path("items").size());
                assertEquals(
                        12,
                        jdbc.queryForObject(
                                """
                                SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11', '12')
                                """,
                                Integer.class));
                if (run == 0) {
                    var competing =
                            new ProcessBuilder(command.command())
                                    .redirectErrorStream(true)
                                    .redirectOutput(directory.resolve("competitor.log").toFile());
                    competing.environment().putAll(command.environment());
                    Process contender = competing.start();
                    try {
                        assertTrue(contender.waitFor(20, TimeUnit.SECONDS));
                        assertEquals(1, contender.exitValue());
                    } finally {
                        if (contender.isAlive()) contender.destroyForcibly().waitFor();
                    }
                    assertEquals(
                            200,
                            send(
                                            client,
                                            HttpRequest.newBuilder(origin.resolve("/api/v1/status"))
                                                    .GET())
                                    .statusCode());
                    try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                        var ready = new java.util.concurrent.CyclicBarrier(2);
                        var writes =
                                workers.invokeAll(
                                        java.util.List.of(first, second).stream()
                                                .map(
                                                        job ->
                                                                (java.util.concurrent.Callable<
                                                                                Void>)
                                                                        () -> {
                                                                            ready.await(
                                                                                    5,
                                                                                    TimeUnit
                                                                                            .SECONDS);
                                                                            prepareCompletion(
                                                                                    history, job);
                                                                            history.completeRunning(
                                                                                    job, 1, report);
                                                                            return null;
                                                                        })
                                                .toList(),
                                        20,
                                        TimeUnit.SECONDS);
                        for (var write : writes) write.get();
                    }
                    assertEquals(
                            1, jdbc.queryForObject("SELECT count(*) FROM websites", Integer.class));
                    assertEquals(
                            1, jdbc.queryForObject("SELECT count(*) FROM origins", Integer.class));
                    assertEquals(
                            2,
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM audit_reports", Integer.class));
                    history.enqueue(interrupted, 1, 100, 1000, 250);
                    var running =
                            new com.crawlsight.api.jobs.CrawlJob(
                                    interrupted.id(),
                                    interrupted.destination(),
                                    com.crawlsight.api.jobs.CrawlJob.State.RUNNING,
                                    interrupted.submittedAt(),
                                    java.time.Instant.now(),
                                    null,
                                    null,
                                    interrupted.progress());
                    assertTrue(
                            history.update(running, com.crawlsight.api.jobs.CrawlJob.State.QUEUED));
                    history.progress(running);
                    var exhaustedJobs =
                            new com.crawlsight.persistence.CrawlHistory(
                                    jdbc,
                                    transactions,
                                    new com.crawlsight.persistence.CrawlHistory.StorageLimits(
                                            Duration.ofDays(30), 3, 5, 1024));
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.crawlsight.persistence.CrawlHistory.StorageQuotaExceeded.class,
                            () -> exhaustedJobs.enqueue(completedJob(), 1, 100, 1000, 250));
                    var completion =
                            new com.crawlsight.api.jobs.CrawlJob(
                                    running.id(),
                                    running.destination(),
                                    com.crawlsight.api.jobs.CrawlJob.State.COMPLETED,
                                    running.submittedAt(),
                                    running.startedAt(),
                                    java.time.Instant.now(),
                                    null,
                                    running.progress());
                    for (var bound :
                            java.util.List.of(
                                    new com.crawlsight.persistence.CrawlHistory.StorageLimits(
                                            Duration.ofDays(30), 10, 2, 1024),
                                    new com.crawlsight.persistence.CrawlHistory.StorageLimits(
                                            Duration.ofDays(30), 10, 5, 4))) {
                        var constrained =
                                new com.crawlsight.persistence.CrawlHistory(
                                        jdbc, transactions, bound);
                        org.junit.jupiter.api.Assertions.assertThrows(
                                com.crawlsight.persistence.CrawlHistory.StorageQuotaExceeded.class,
                                () -> constrained.completeRunning(completion, 1, report));
                        assertEquals(
                                com.crawlsight.api.jobs.CrawlJob.State.RUNNING,
                                history.find(running.id()).orElseThrow().state());
                    }
                    var activeAudit = origin.resolve("/api/v1/history/reports/" + running.id());
                    assertEquals(
                            404,
                            send(client, HttpRequest.newBuilder(activeAudit).DELETE())
                                    .statusCode());

                    org.junit.jupiter.api.Assertions.assertThrows(
                            org.springframework.dao.DataIntegrityViolationException.class,
                            () ->
                                    history.completeRunning(
                                            new com.crawlsight.api.jobs.CrawlJob(
                                                    running.id(),
                                                    running.destination(),
                                                    com.crawlsight.api.jobs.CrawlJob.State
                                                            .COMPLETED,
                                                    running.submittedAt(),
                                                    running.startedAt(),
                                                    java.time.Instant.now(),
                                                    null,
                                                    running.progress()),
                                            1,
                                            new byte[0]));
                    assertEquals(
                            com.crawlsight.api.jobs.CrawlJob.State.RUNNING,
                            history.find(running.id()).orElseThrow().state());
                } else {
                    var recovered =
                            send(
                                    client,
                                    HttpRequest.newBuilder(
                                                    origin.resolve(
                                                            "/api/v1/jobs/" + interrupted.id()))
                                            .GET());
                    assertEquals(200, recovered.statusCode());
                    assertEquals(
                            "FAILED", JSON.readTree(recovered.body()).path("state").asString());
                    assertEquals(
                            "Interrupted by server restart.",
                            JSON.readTree(recovered.body()).path("reason").asString());
                    var jobs =
                            send(
                                    client,
                                    HttpRequest.newBuilder(origin.resolve("/api/v1/jobs")).GET());
                    assertEquals(3, JSON.readTree(jobs.body()).size());
                }
                var sites =
                        send(
                                client,
                                HttpRequest.newBuilder(origin.resolve("/api/v1/history/websites"))
                                        .GET());
                assertEquals(200, sites.statusCode());
                assertEquals(1, JSON.readTree(sites.body()).path("items").size());
                var historical =
                        send(
                                client,
                                HttpRequest.newBuilder(
                                                origin.resolve(
                                                        "/api/v1/history/reports/" + first.id()))
                                        .GET());
                assertEquals(200, historical.statusCode());
                assertEquals("{}", historical.body());
                String path = "/api/v1/jobs/" + first.id();
                var job = send(client, HttpRequest.newBuilder(origin.resolve(path)).GET());
                assertEquals(200, job.statusCode());
                assertEquals("COMPLETED", JSON.readTree(job.body()).path("state").asString());
                assertEquals(1, JSON.readTree(job.body()).path("maxPages").asInt());
                var saved =
                        send(
                                client,
                                HttpRequest.newBuilder(origin.resolve(path + "/report")).GET());
                assertEquals(200, saved.statusCode());
                assertEquals("{}", saved.body());
                if (run == 1) {
                    jdbc.update(
                            "UPDATE crawl_jobs SET finished_at = now() - interval '31 days' WHERE"
                                    + " id = ?",
                            second.id());
                    history.pruneExpired(java.time.Instant.now());
                    assertTrue(history.find(second.id()).isEmpty());
                    assertTrue(history.report(second.id()).isEmpty());
                    assertTrue(history.find(interrupted.id()).isPresent());
                    URI audit = origin.resolve("/api/v1/history/reports/" + first.id());
                    assertEquals(
                            204, send(client, HttpRequest.newBuilder(audit).DELETE()).statusCode());
                    assertEquals(
                            404, send(client, HttpRequest.newBuilder(audit).GET()).statusCode());
                    assertEquals(
                            404, send(client, HttpRequest.newBuilder(audit).DELETE()).statusCode());
                    assertEquals(
                            0,
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM audit_reports", Integer.class));
                    postgres.stop();
                    assertError(
                            send(client, HttpRequest.newBuilder(audit).GET()),
                            503,
                            "JOB_STORAGE_UNAVAILABLE");
                }
            } finally {
                server.destroy();
                if (!server.waitFor(8, TimeUnit.SECONDS)) server.destroyForcibly().waitFor();
            }
        }
    }

    private static com.crawlsight.api.jobs.CrawlJob completedJob() {
        var now = java.time.Instant.now();
        return new com.crawlsight.api.jobs.CrawlJob(
                java.util.UUID.randomUUID(),
                URI.create("https://example.test/"),
                com.crawlsight.api.jobs.CrawlJob.State.COMPLETED,
                now,
                now,
                now,
                null,
                new com.crawlsight.crawler.SiteCrawler.Progress(1, 1, 0, 0));
    }

    private static ProcessBuilder launch(Path log, String port) {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        return new ProcessBuilder(
                        java.toString(),
                        "-jar",
                        System.getProperty("crawlsight.jar"),
                        "serve",
                        port)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
    }

    private static URI awaitAddress(Process server, Path log) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (server.isAlive() && System.nanoTime() < deadline) {
            var match = ADDRESS.matcher(Files.readString(log));
            if (match.find()) return URI.create(match.group(1));
            Thread.sleep(30);
        }
        throw new AssertionError("Packaged API failed to start: " + Files.readString(log));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
            throws Exception {
        return client.send(
                request.timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static int rawStatus(URI origin, String headers) throws Exception {
        return rawStatus(origin, "GET /api/v1/status", headers);
    }

    private static int rawStatus(URI origin, String requestLine, String headers) throws Exception {
        try (var socket = new Socket("127.0.0.1", origin.getPort())) {
            socket.setSoTimeout(5000);
            String request =
                    requestLine
                            + " HTTP/1.1\r\nConnection: close\r\n"
                            + (headers.isEmpty() ? "" : headers + "\r\n")
                            + "\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.shutdownOutput();
            String response =
                    new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            return Integer.parseInt(response.split(" ", 3)[1]);
        }
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode(), response.body());
        assertJson(response);
        var body = JSON.readTree(response.body());
        assertEquals(code, body.path("code").asString());
        assertFalse(body.path("message").asString("").isBlank());
        assertEquals(2, body.size());
    }

    private static void assertJson(HttpResponse<String> response) {
        assertTrue(
                response.headers()
                        .firstValue("content-type")
                        .orElse("")
                        .startsWith("application/json"));
    }
}
