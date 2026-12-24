package com.crawlsight.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

class PinnedHttpTransportTest {
    private static final String HOST = "crawlsight-fixture.invalid";
    private static final byte[] BODY = "fixture response".getBytes(StandardCharsets.UTF_8);

    @TempDir Path directory;

    @Test
    void usesPinnedAddressAndOriginalHostAndNeverFollowsRedirects() throws Exception {
        var host = new AtomicReference<String>();
        var agent = new AtomicReference<String>();
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        requests.incrementAndGet();
                        agent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
                        host.set(exchange.getRequestHeaders().getFirst("Host"));
                        if (exchange.getRequestURI().getPath().equals("/redirect")) {
                            exchange.getResponseHeaders()
                                    .set("Location", "http://localhost:" + port + "/target");
                            exchange.sendResponseHeaders(302, -1);
                            return;
                        }
                        exchange.sendResponseHeaders(200, BODY.length);
                        exchange.getResponseBody().write(BODY);
                    }
                });
        server.start();
        URI origin = URI.create("http://" + HOST + ":" + port + "/");
        try (var transport = transport(origin, SSLContext.getDefault())) {
            assertEquals(200, transport.fetch(origin, 64).statusCode());
            assertEquals(HOST + ":" + port, host.get());
            assertEquals(HttpFetcher.USER_AGENT, agent.get());
            assertEquals(302, transport.fetch(origin.resolve("redirect"), 64).statusCode());
            assertEquals(2, requests.get());
            assertThrows(
                    IllegalArgumentException.class,
                    () -> transport.fetch(URI.create("http://localhost:" + port + "/target"), 64));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            transport.fetch(
                                    URI.create("https://" + HOST + ":" + port + "/target"), 64));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            transport.fetch(
                                    URI.create("http://" + HOST + ":" + (port == 80 ? 81 : 80)),
                                    64));
            assertEquals(2, requests.get());
            var error = assertThrows(IOException.class, () -> transport.fetch(origin, 4));
            assertTrue(error.getMessage().contains("exceeds 4 bytes"), error::getMessage);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void doesNotFallBackToSystemDnsAfterAConnectionFailure() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        requests.incrementAndGet();
                        exchange.sendResponseHeaders(204, -1);
                    }
                });
        server.start();
        URI origin = URI.create("http://localhost:" + server.getAddress().getPort() + "/");
        try (var transport =
                new PinnedHttpTransport(
                        origin,
                        List.of(InetAddress.getByName("127.0.0.2")),
                        SSLContext.getDefault())) {
            assertThrows(IOException.class, () -> transport.fetch(origin, 64));
            assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void preservesTlsSniAndVerifiesCertificateAgainstTheOriginalHostname() throws Exception {
        var contexts = tlsContexts();
        var requests = new AtomicInteger();
        var requestedName = new AtomicReference<String>();
        var host = new AtomicReference<String>();
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(contexts.server()));
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        requests.incrementAndGet();
                        var session =
                                (ExtendedSSLSession) ((HttpsExchange) exchange).getSSLSession();
                        var serverName = (SNIHostName) session.getRequestedServerNames().getFirst();
                        requestedName.set(serverName.getAsciiName());
                        host.set(exchange.getRequestHeaders().getFirst("Host"));
                        exchange.sendResponseHeaders(204, -1);
                    }
                });
        server.start();
        int port = server.getAddress().getPort();
        try (var correct =
                        transport(
                                URI.create("https://" + HOST + ":" + port + "/"),
                                contexts.client());
                var wrong =
                        transport(
                                URI.create("https://wrong.invalid:" + port + "/"),
                                contexts.client());
                var untrusted =
                        transport(
                                URI.create("https://" + HOST + ":" + port + "/"),
                                SSLContext.getDefault())) {
            URI url = URI.create("https://" + HOST + ":" + port + "/");
            assertEquals(204, correct.fetch(url, 64).statusCode());
            assertEquals(HOST, requestedName.get());
            assertEquals(HOST + ":" + port, host.get());
            assertThrows(
                    IOException.class,
                    () -> wrong.fetch(URI.create("https://wrong.invalid:" + port + "/"), 64));
            assertThrows(IOException.class, () -> untrusted.fetch(url, 64));
            assertEquals(1, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void interruptReleasesARequestWaitingForAResponse() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        entered.countDown();
                        release.await();
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                });
        server.start();
        URI origin = URI.create("http://" + HOST + ":" + server.getAddress().getPort() + "/");
        try (var transport = transport(origin, SSLContext.getDefault())) {
            Thread worker =
                    Thread.ofPlatform()
                            .start(
                                    () -> {
                                        try {
                                            transport.fetch(origin, 64);
                                        } catch (Exception exception) {
                                            failure.set(exception);
                                        }
                                    });
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                worker.interrupt();
                worker.join(3000);
                assertFalse(worker.isAlive());
                assertInstanceOf(InterruptedException.class, failure.get());
            } finally {
                worker.interrupt();
                release.countDown();
            }
        } finally {
            server.stop(0);
        }
    }

    private static PinnedHttpTransport transport(URI origin, SSLContext context) throws Exception {
        return new PinnedHttpTransport(
                origin, List.of(InetAddress.getByName("127.0.0.1")), context);
    }

    private TlsContexts tlsContexts() throws Exception {
        Path store = directory.resolve("fixture.p12");
        Path log = directory.resolve("keytool.log");
        String password = "fixture-password";
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Process generator =
                new ProcessBuilder(
                                keytool.toString(),
                                "-genkeypair",
                                "-alias",
                                "fixture",
                                "-keyalg",
                                "EC",
                                "-dname",
                                "CN=" + HOST,
                                "-ext",
                                "SAN=dns:" + HOST,
                                "-storetype",
                                "PKCS12",
                                "-keystore",
                                store.toString(),
                                "-storepass",
                                password,
                                "-validity",
                                "1",
                                "-noprompt")
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try {
            assertTrue(generator.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, generator.exitValue(), Files.readString(log));
        } finally {
            if (generator.isAlive()) generator.destroyForcibly();
        }
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) {
            keys.load(input, password.toCharArray());
        }
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password.toCharArray());
        var server = SSLContext.getInstance("TLS");
        server.init(managers.getKeyManagers(), null, null);
        var trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("fixture", keys.getCertificate("fixture"));
        var trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trusted.init(trust);
        var client = SSLContext.getInstance("TLS");
        client.init(null, trusted.getTrustManagers(), null);
        return new TlsContexts(server, client);
    }

    private record TlsContexts(SSLContext server, SSLContext client) {}
}
