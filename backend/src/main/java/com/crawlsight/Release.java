package com.crawlsight;

/** Spring Boot writes the Maven project version into the executable JAR manifest. */
public final class Release {
    public static final String VERSION =
            java.util.Objects.requireNonNullElse(
                    Release.class.getPackage().getImplementationVersion(), "dev");
    public static final String JAR = "crawl-sight-" + VERSION + ".jar";

    private Release() {}
}
