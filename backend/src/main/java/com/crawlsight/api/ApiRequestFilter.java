package com.crawlsight.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class ApiRequestFilter extends OncePerRequestFilter {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String authority = ApiServer.ADDRESS + ":" + request.getLocalPort();
        if (!Collections.list(request.getHeaders("Host")).equals(List.of(authority))) {
            reject(response, 403, "INVALID_HOST", "Use the printed loopback API address.");
            return;
        }
        if (!READ_METHODS.contains(request.getMethod())) {
            var origins = Collections.list(request.getHeaders("Origin"));
            if (!origins.isEmpty() && !origins.equals(List.of("http://" + authority))) {
                reject(response, 403, "INVALID_ORIGIN", "The request origin must match the loopback API address.");
                return;
            }
            if ((request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) && !isJson(request.getContentType())) {
                reject(response, 415, "UNSUPPORTED_MEDIA_TYPE", "Use application/json for request bodies.");
                return;
            }
        }
        chain.doFilter(request, response);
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

    private static void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        JSON.writeValue(response.getOutputStream(), new ApiErrorController.ApiError(code, message));
    }
}
