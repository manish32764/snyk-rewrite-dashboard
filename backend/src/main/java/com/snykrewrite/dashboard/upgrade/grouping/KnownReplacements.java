package com.snykrewrite.dashboard.upgrade.grouping;

import java.util.List;

/**
 * What to do about a vulnerable jar that has no fixed release: most are abandoned lines with a well-known
 * successor. Advice, not automation - the successor usually has a different API.
 */
public final class KnownReplacements {

    private record Replacement(String groupId, String artifactPrefix, String advice) {
    }

    private static final List<Replacement> KNOWN = List.of(
            new Replacement("commons-lang", "commons-lang", "Replace with org.apache.commons:commons-lang3 (package org.apache.commons.lang3)."),
            new Replacement("commons-collections", "commons-collections", "Replace with org.apache.commons:commons-collections4."),
            new Replacement("commons-httpclient", "commons-httpclient", "Replace with org.apache.httpcomponents.client5:httpclient5."),
            new Replacement("io.jsonwebtoken", "jjwt", "Move to io.jsonwebtoken:jjwt-api + jjwt-impl + jjwt-jackson 0.12.x (the single jjwt jar is discontinued)."),
            new Replacement("io.springfox", "", "Replace Springfox (unmaintained) with org.springdoc:springdoc-openapi-starter-webmvc-ui (Boot 3) or springdoc-openapi-ui 1.8 (Boot 2)."),
            new Replacement("log4j", "log4j", "Replace Log4j 1.x with org.apache.logging.log4j:log4j-core 2.x, or bridge via log4j-1.2-api."),
            new Replacement("com.alibaba", "fastjson", "Move to com.alibaba.fastjson2:fastjson2 (compatible API in com.alibaba.fastjson2.JSON)."),
            new Replacement("org.codehaus.jackson", "", "Jackson 1.x is end-of-life: move to com.fasterxml.jackson.core:jackson-databind 2.x."),
            new Replacement("dom4j", "dom4j", "Replace with org.dom4j:dom4j 2.1.x."),
            new Replacement("c3p0", "c3p0", "Replace with com.zaxxer:HikariCP (Spring Boot's default pool)."),
            new Replacement("com.mchange", "c3p0", "Replace with com.zaxxer:HikariCP (Spring Boot's default pool)."),
            new Replacement("javax.servlet", "", "Provided by the servlet container; on Spring Boot 3+ use jakarta.servlet-api."),
            new Replacement("org.apache.velocity", "velocity", "Move to org.apache.velocity:velocity-engine-core 2.x."),
            new Replacement("struts", "", "Struts 1 is end-of-life: plan a move to Spring MVC."),
            new Replacement("xalan", "xalan", "Use the JDK's built-in XSLT (javax.xml.transform) and drop xalan."),
            new Replacement("org.mortbay.jetty", "", "Jetty 6 is end-of-life: move to org.eclipse.jetty 12 or embedded Tomcat."),
            new Replacement("com.google.code.gson", "gson", "Upgrade to the latest com.google.code.gson:gson 2.x."),
            new Replacement("org.bouncycastle", "bcprov-jdk15on", "Renamed: bcprov-jdk15on ends at 1.70. Replace with org.bouncycastle:bcprov-jdk18on (same packages), and bcpkix/bcutil-jdk15on with their -jdk18on artifacts."),
            new Replacement("org.bouncycastle", "bcpkix-jdk15on", "Renamed: replace with org.bouncycastle:bcpkix-jdk18on (same packages)."),
            new Replacement("org.lz4", "lz4-java", "Moved: lz4-java 1.8.1+ is published as at.yawk.lz4:lz4-java (same packages) - exclude org.lz4:lz4-java and add the new coordinate."),
            new Replacement("org.springframework.cloud", "spring-cloud-gateway-server", "Split in Spring Cloud Gateway 4.1+/5: use spring-cloud-starter-gateway-server-webflux (or -webmvc) with the Spring Cloud release train."));

    public static final String DEFAULT_ADVICE =
            "No fixed release yet: check whether it is still needed (remove it), replace it, or record the accepted risk and re-check after the next scan.";

    private KnownReplacements() {
    }

    public static String adviceFor(String packageName) {
        int colon = packageName.indexOf(':');
        String group = colon < 0 ? "" : packageName.substring(0, colon);
        String artifact = colon < 0 ? packageName : packageName.substring(colon + 1);
        return KNOWN.stream()
                .filter(r -> r.groupId().equals(group) && artifact.startsWith(r.artifactPrefix()))
                .map(Replacement::advice)
                .findFirst()
                .orElse(DEFAULT_ADVICE);
    }
}
