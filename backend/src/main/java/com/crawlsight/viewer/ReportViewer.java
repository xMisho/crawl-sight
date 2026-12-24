package com.crawlsight.viewer;

import com.crawlsight.compare.CrawlComparison;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Map;

public final class ReportViewer implements AutoCloseable {
    private static final int MAX_REQUEST_BYTES = 32 * 1024 * 1024;
    private static final JsonMapper JSON =
            JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final HttpServer server;
    private final String host;

    private ReportViewer(HttpServer server) {
        this.server = server;
        host = "127.0.0.1:" + server.getAddress().getPort();
    }

    public static ReportViewer start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        var viewer = new ReportViewer(server);
        server.createContext("/", viewer::handle);
        server.start();
        return viewer;
    }

    public URI address() {
        return URI.create("http://" + host);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set(
                    "Content-Security-Policy",
                    "default-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors"
                            + " 'none'");
            if (!host.equals(exchange.getRequestHeaders().getFirst("Host"))) {
                error(exchange, 403, "Open the viewer using its printed localhost address.");
                return;
            }

            String path = exchange.getRequestURI().getPath();
            if (path.equals("/compare")) {
                compare(exchange);
            } else if (exchange.getRequestMethod().equals("GET")) {
                switch (path) {
                    case "/" -> asset(exchange, "index.html", "text/html; charset=UTF-8");
                    case "/style.css" -> asset(exchange, "style.css", "text/css; charset=UTF-8");
                    case "/app.js" -> asset(exchange, "app.js", "text/javascript; charset=UTF-8");
                    default -> error(exchange, 404, "Not found.");
                }
            } else {
                error(exchange, 405, "Method not allowed.");
            }
        }
    }

    private void compare(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestMethod().equals("POST")) {
            error(exchange, 405, "Use POST to compare reports.");
            return;
        }
        if (!address().toString().equals(exchange.getRequestHeaders().getFirst("Origin"))) {
            error(exchange, 403, "Compare reports from the local viewer page.");
            return;
        }
        if (!"application/json"
                .equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Content-Type"))) {
            error(exchange, 415, "Expected a JSON request.");
            return;
        }

        byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
        if (body.length > MAX_REQUEST_BYTES) {
            error(exchange, 413, "Reports exceed the 32 MiB combined request limit.");
            return;
        }
        try {
            var request = JSON.readTree(body);
            if (request == null || !request.isObject()) {
                throw new IllegalArgumentException("Choose two CrawlSight JSON reports.");
            }
            var comparison =
                    CrawlComparison.standard()
                            .compare(request.path("before"), request.path("after"));
            respond(exchange, 200, "application/json", JSON.writeValueAsBytes(comparison));
        } catch (IllegalArgumentException | JacksonException exception) {
            error(exchange, 400, exception.getMessage());
        }
    }

    private static void asset(HttpExchange exchange, String name, String type) throws IOException {
        try (var asset = ReportViewer.class.getResourceAsStream("/report-viewer/" + name)) {
            if (asset == null) {
                error(exchange, 404, "Viewer asset missing.");
                return;
            }
            respond(exchange, 200, type, asset.readAllBytes());
        }
    }

    private static void error(HttpExchange exchange, int status, String message)
            throws IOException {
        respond(
                exchange,
                status,
                "application/json",
                JSON.writeValueAsBytes(
                        Map.of("error", message == null ? "Invalid report." : message)));
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
