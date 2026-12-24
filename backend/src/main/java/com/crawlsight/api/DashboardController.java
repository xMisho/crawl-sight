package com.crawlsight.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class DashboardController {
    private static final Pattern ASSET = Pattern.compile("[A-Za-z0-9_-]+\\.(js|css)");
    private static final Pattern ROUTE = Pattern.compile("(?:/[A-Za-z0-9_-]+)+/?");
    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'";

    @GetMapping("/dashboard")
    ResponseEntity<Void> root() {
        return ResponseEntity.status(308).location(URI.create("/dashboard/")).build();
    }

    @GetMapping("/dashboard/")
    ResponseEntity<Resource> index() {
        var resource = new ClassPathResource("dashboard/index.html");
        if (!resource.exists()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noCache())
                .header("Content-Security-Policy", CONTENT_SECURITY_POLICY)
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }

    @GetMapping("/dashboard/assets/{name}")
    ResponseEntity<Resource> asset(@PathVariable String name) {
        if (!ASSET.matcher(name).matches()) return ResponseEntity.notFound().build();
        var resource = new ClassPathResource("dashboard/assets/" + name);
        if (!resource.exists()) return ResponseEntity.notFound().build();
        var type =
                MediaTypeFactory.getMediaType(resource).orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)))
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }

    @GetMapping("/dashboard/{*path}")
    ResponseEntity<Resource> navigation(
            @PathVariable String path,
            @RequestHeader(name = "Accept", defaultValue = "") String accept) {
        if (path.equals("/assets")
                || path.startsWith("/assets/")
                || !ROUTE.matcher(path).matches()
                || !accept.contains("text/html")) {
            return ResponseEntity.notFound().build();
        }
        return index();
    }
}
