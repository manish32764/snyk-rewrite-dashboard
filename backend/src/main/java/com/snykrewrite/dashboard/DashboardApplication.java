package com.snykrewrite.dashboard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point. The application is organised as vertical slices (bounded contexts):
 * <ul>
 *   <li>{@code project}        - catalogue of scanned repositories</li>
 *   <li>{@code ingestion}      - format-agnostic report upload and parsing</li>
 *   <li>{@code findings}       - issue lifecycle across scan snapshots</li>
 *   <li>{@code portfolio}      - read models behind the dashboard</li>
 *   <li>{@code upgrade}        - recommendations, vulnerability intelligence, OpenRewrite export</li>
 *   <li>{@code compatibility}  - jdeps/javap/source introspection of a proposed upgrade</li>
 * </ul>
 * Each slice exposes ports (interfaces) and keeps adapters (HTTP, JDBC, JDK tools) behind them.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class DashboardApplication {

    public static void main(String[] args) {
        SpringApplication.run(DashboardApplication.class, args);
    }
}
