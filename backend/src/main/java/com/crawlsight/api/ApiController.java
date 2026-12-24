package com.crawlsight.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ApiController {
    private final boolean postgres;

    public ApiController(@Value("${crawlsight.postgres:false}") boolean postgres) {
        this.postgres = postgres;
    }

    @GetMapping(path = "/api/v1/status", produces = MediaType.APPLICATION_JSON_VALUE)
    public StatusResponse status() {
        return new StatusResponse(
                "CrawlSight",
                "ok",
                1,
                new Capabilities(postgres ? "postgresql" : "memory", postgres));
    }

    public record StatusResponse(
            String service, String status, int apiVersion, Capabilities capabilities) {}

    public record Capabilities(String storageMode, boolean historicalAudits) {}
}
