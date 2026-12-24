package com.crawlsight.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class ApiRequestFilter extends OncePerRequestFilter {
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final int MAX_COMPARISON_BYTES = 20 * 1024 * 1024;
    private final Semaphore comparisonSlots = new Semaphore(2);
    private final Semaphore regressionEvidenceSlots = new Semaphore(2);
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String authority = ApiServer.ADDRESS + ":" + request.getLocalPort();
        if (!Collections.list(request.getHeaders("Host")).equals(List.of(authority))) {
            reject(response, 403, "INVALID_HOST", "Use the printed loopback API address.");
            return;
        }
        if (!READ_METHODS.contains(request.getMethod())) {
            var origins = Collections.list(request.getHeaders("Origin"));
            if (!origins.isEmpty() && !origins.equals(List.of("http://" + authority))) {
                reject(
                        response,
                        403,
                        "INVALID_ORIGIN",
                        "The request origin must match the loopback API address.");
                return;
            }
        }
        boolean uploadedComparison =
                "POST".equals(request.getMethod())
                        && "/api/v1/compare".equals(request.getRequestURI());
        boolean historicalComparison =
                ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                        && "/api/v1/history/compare".equals(request.getRequestURI());
        boolean comparison = uploadedComparison || historicalComparison;
        int maxBytes = uploadedComparison ? MAX_COMPARISON_BYTES : MAX_BODY_BYTES;
        if (request.getContentLengthLong() > maxBytes) {
            rejectOversized(response, maxBytes);
            return;
        }
        boolean regressionEvidence =
                ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                        && request.getRequestURI().startsWith("/api/v1/regressions/");
        if (regressionEvidence && !regressionEvidenceSlots.tryAcquire()) {
            reject(
                    response,
                    429,
                    "REGRESSION_EVIDENCE_BUSY",
                    "Two regression evidence requests are already in progress.");
            return;
        }
        if (comparison && !comparisonSlots.tryAcquire()) {
            reject(response, 429, "COMPARISON_BUSY", "Two comparisons are already in progress.");
            return;
        }
        try {
            dispatch(request, response, chain, maxBytes);
        } finally {
            if (comparison) comparisonSlots.release();
            if (regressionEvidence) regressionEvidenceSlots.release();
        }
    }

    private static void dispatch(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain,
            int maxBytes)
            throws ServletException, IOException {
        if (request.getContentLengthLong() == 0) {
            chain.doFilter(request, response);
            return;
        }
        byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            rejectOversized(response, maxBytes);
            return;
        }
        if (body.length > 0
                && !READ_METHODS.contains(request.getMethod())
                && !isJson(request.getContentType())) {
            reject(
                    response,
                    415,
                    "UNSUPPORTED_MEDIA_TYPE",
                    "Use application/json for request bodies.");
            return;
        }
        chain.doFilter(new BufferedRequest(request, body), response);
    }

    private static void rejectOversized(HttpServletResponse response, int maxBytes)
            throws IOException {
        String limit = maxBytes == MAX_COMPARISON_BYTES ? "20 MiB" : "16 KiB";
        reject(
                response,
                413,
                "REQUEST_BODY_TOO_LARGE",
                "Request bodies are limited to " + limit + ".");
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final ServletInputStream input;
        private final int length;

        private BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            length = body.length;
            var bytes = new ByteArrayInputStream(body);
            input =
                    new ServletInputStream() {
                        @Override
                        public int read() {
                            return bytes.read();
                        }

                        @Override
                        public int read(byte[] target, int offset, int count) {
                            return bytes.read(target, offset, count);
                        }

                        @Override
                        public boolean isFinished() {
                            return bytes.available() == 0;
                        }

                        @Override
                        public boolean isReady() {
                            return true;
                        }

                        @Override
                        public void setReadListener(ReadListener listener) {
                            throw new UnsupportedOperationException(
                                    "API request bodies use synchronous reads.");
                        }
                    };
        }

        @Override
        public ServletInputStream getInputStream() {
            return input;
        }

        @Override
        public int getContentLength() {
            return length;
        }

        @Override
        public long getContentLengthLong() {
            return length;
        }

        @Override
        public BufferedReader getReader() {
            var name = getCharacterEncoding();
            var charset = name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
            return new BufferedReader(new InputStreamReader(input, charset));
        }
    }

    private static boolean isJson(String contentType) {
        if (contentType == null) return false;
        try {
            var type = MediaType.parseMediaType(contentType);
            return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(type);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static void reject(
            HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        JSON.writeValue(response.getOutputStream(), new ApiErrorController.ApiError(code, message));
    }
}
