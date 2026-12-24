package com.crawlsight.api;

import com.crawlsight.CrawlSightApplication;

import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.ArrayList;
import java.util.List;

public final class ApiServer {
    static final String ADDRESS = "127.0.0.1";

    private ApiServer() {}

    public static int start(String[] args) {
        boolean postgres = args.length > 1 && "--postgres".equals(args[1]);
        int port;
        try {
            port = requestedPort(args, postgres ? 2 : 1);
        } catch (IllegalArgumentException exception) {
            System.err.println(
                    "Usage: java -jar "
                            + com.crawlsight.Release.JAR
                            + " serve [--postgres] [port]");
            System.err.println("Port must be an integer between 0 and 65535.");
            return 2;
        }

        var settings =
                new ArrayList<>(
                        List.of(
                                "--spring.main.web-application-type=servlet",
                                "--server.address=" + ADDRESS,
                                "--server.port=" + port,
                                "--server.shutdown=graceful",
                                "--server.forward-headers-strategy=none",
                                "--server.servlet.context-path=",
                                "--spring.mvc.servlet.path=/",
                                "--spring.web.resources.add-mappings=false"));
        if (postgres) {
            settings.add("--spring.autoconfigure.exclude=");
            settings.add("--crawlsight.postgres=true");
            settings.add("--spring.jpa.hibernate.ddl-auto=validate");
            settings.add("--spring.jpa.open-in-view=false");
            settings.add("--spring.datasource.hikari.connection-timeout=3000");
            settings.add("--spring.datasource.hikari.validation-timeout=2000");
            settings.add("--spring.datasource.hikari.data-source-properties.connectTimeout=3");
            settings.add("--spring.datasource.hikari.data-source-properties.socketTimeout=20");
        }
        try {
            var context =
                    new SpringApplicationBuilder(CrawlSightApplication.class)
                            .web(WebApplicationType.SERVLET)
                            .bannerMode(Banner.Mode.OFF)
                            .properties("logging.level.root=ERROR")
                            .run(settings.toArray(String[]::new));
            String boundPort = context.getEnvironment().getRequiredProperty("local.server.port");
            System.out.printf("CrawlSight API: http://%s:%s%n", ADDRESS, boundPort);
            return 0;
        } catch (RuntimeException exception) {
            System.err.println("Could not start the CrawlSight API.");
            return 1;
        }
    }

    private static int requestedPort(String[] args, int index) {
        if (args.length > index + 1) throw new IllegalArgumentException();
        int port = args.length > index ? Integer.parseInt(args[index]) : 8080;
        if (port < 0 || port > 65535) throw new IllegalArgumentException();
        return port;
    }
}
