package com.crawlsight.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

class ReportViewerTest {
    @Test
    void servesPackagedAssetsAndComparesReports() throws Exception {
        try (var viewer = ReportViewer.start(0);
                var client = HttpClient.newHttpClient()) {
            var page = send(client, HttpRequest.newBuilder(viewer.address()).GET());
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("Compare crawl reports"));
            var script =
                    send(client, HttpRequest.newBuilder(viewer.address().resolve("/app.js")).GET());
            assertEquals(200, script.statusCode());

            String body =
                    """
                    {
                      "before": {"schemaVersion":1,"coverage":{"urls":[]},"findings":[{
                        "key":{"rule":"MISSING_PAGE_TITLE","source":"https://example.test/","target":"","qualifier":""},
                        "message":"Missing page title","evidence":{}
                      }]},
                      "after": {"schemaVersion":1,"findings":[],"coverage":{"urls":[{
                        "url":"https://example.test/","state":"FETCHED","statusCode":200,"html":{"title":"Fixed"}
                      }]}}
                    }
                    """;
            var response = compare(client, viewer, viewer.address().toString(), body);
            assertEquals(200, response.statusCode(), response.body());
            var changes = JsonMapper.builder().build().readTree(response.body());
            assertEquals("RESOLVED", changes.at("/changes/0/status").asString());
        }
    }

    @Test
    void rejectsOffOriginAndInvalidRequests() throws Exception {
        try (var viewer = ReportViewer.start(0);
                var client = HttpClient.newHttpClient()) {
            var offOrigin = compare(client, viewer, "https://example.test", "{}");
            assertEquals(403, offOrigin.statusCode());
            var invalid = compare(client, viewer, viewer.address().toString(), "{bad json");
            assertEquals(400, invalid.statusCode());
        }
    }

    private static HttpResponse<String> compare(
            HttpClient client, ReportViewer viewer, String origin, String body)
            throws IOException, InterruptedException {
        return send(
                client,
                HttpRequest.newBuilder(viewer.address().resolve("/compare"))
                        .header("Origin", origin)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
            throws IOException, InterruptedException {
        return client.send(
                request.timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
