package com.crawlsight.api;

import com.crawlsight.CrawlSightApplication;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

public final class ApiServer {
    static final String ADDRESS = "127.0.0.1";

    private ApiServer() {}

    public static int start(String[] args) {
        int port;
        try {
            port = requestedPort(args);
        } catch (IllegalArgumentException exception) {
            System.err.println("Usage: java -jar crawl-sight-0.3.0.jar serve [port]");
            System.err.println("Port must be an integer between 0 and 65535.");
            return 2;
        }

        try {
            var context = new SpringApplicationBuilder(CrawlSightApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .bannerMode(Banner.Mode.OFF)
                    .properties("logging.level.root=ERROR")
                    .run("--spring.main.web-application-type=servlet", "--server.address=" + ADDRESS,
                            "--server.port=" + port, "--server.shutdown=graceful",
                            "--server.forward-headers-strategy=none",
                            "--server.servlet.context-path=", "--spring.mvc.servlet.path=/",
                            "--spring.web.resources.add-mappings=false");
            String boundPort = context.getEnvironment().getRequiredProperty("local.server.port");
            System.out.printf("CrawlSight API: http://%s:%s%n", ADDRESS, boundPort);
            return 0;
        } catch (RuntimeException exception) {
            System.err.println("Could not start the CrawlSight API.");
            return 1;
        }
    }

    private static int requestedPort(String[] args) {
        if (args.length > 2) throw new IllegalArgumentException();
        int port = args.length == 2 ? Integer.parseInt(args[1]) : 8080;
        if (port < 0 || port > 65535) throw new IllegalArgumentException();
        return port;
    }
}
