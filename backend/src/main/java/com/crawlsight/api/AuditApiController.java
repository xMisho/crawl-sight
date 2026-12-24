package com.crawlsight.api;

import com.crawlsight.analysis.SeoAuditEngine;
import com.crawlsight.analysis.SeoRule;
import com.crawlsight.api.ApiErrorController.ApiError;
import com.crawlsight.compare.CrawlComparison;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

import java.util.List;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuditApiController {
    private final SeoAuditEngine audits;

    public AuditApiController(SeoAuditEngine audits) {
        this.audits = audits;
    }

    @PostMapping(path = "/compare", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CrawlComparison.Result compare(@RequestBody ComparisonRequest request) {
        return CrawlComparison.standard().compare(request.before(), request.after());
    }

    @GetMapping("/rules")
    public List<SeoRule.Descriptor> rules() {
        return audits.catalogue();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> invalidReport(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError("INVALID_REPORT", exception.getMessage()));
    }

    public record ComparisonRequest(JsonNode before, JsonNode after) {}
}
