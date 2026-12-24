package com.crawlsight.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.util.concurrent.Semaphore;

/** Bound concurrent report reads through response serialization across analysis routes. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class ArchitectureAdmission implements WebMvcConfigurer, HandlerInterceptor {
    private final Semaphore slots = new Semaphore(2);

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this)
                .addPathPatterns(
                        "/api/v1/history/websites/*/trends", "/api/v1/history/progress",
                        "/api/v1/jobs/*/report/action-plan",
                                "/api/v1/history/reports/*/action-plan",
                        "/api/v1/jobs/*/report/architecture/**",
                                "/api/v1/history/reports/*/architecture/**");
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (slots.tryAcquire()) return true;
        response.setStatus(429);
        response.setHeader("Retry-After", "1");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter()
                .write(
                        """
                        {"code":"ARCHITECTURE_BUSY","message":"Two analysis requests are in progress. Retry shortly."}
                        """);
        return false;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception error) {
        slots.release();
    }
}
