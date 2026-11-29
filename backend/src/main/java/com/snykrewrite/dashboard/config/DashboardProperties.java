package com.snykrewrite.dashboard.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Strongly typed, validated view of the {@code dashboard.*} configuration tree. */
@Validated
@ConfigurationProperties(prefix = "dashboard")
public record DashboardProperties(
        @NotNull Cors cors,
        @NotNull Intelligence intelligence,
        @NotNull Compatibility compatibility,
        @NotNull Advisor advisor,
        @NotNull Verification verification) {

    public record Cors(List<String> allowedOrigins) {
    }

    public record Intelligence(@NotNull Snyk snyk, @NotNull Osv osv, @NotNull Duration cacheTtl) {

        public record Snyk(URI baseUrl, String apiVersion, String token, String orgId) {
            public boolean isConfigured() {
                return token != null && !token.isBlank() && orgId != null && !orgId.isBlank();
            }
        }

        public record Osv(boolean enabled, URI baseUrl) {
        }
    }

    public record Compatibility(
            @NotNull Path reposRoot,
            @NotNull Path artifactCacheDir,
            @NotNull Path localMavenRepository,
            @NotNull URI remoteRepositoryUrl,
            String mavenExecutable,
            @NotNull Duration classpathResolutionTimeout,
            @NotNull Duration toolTimeout,
            @Min(1) int maxConcurrentAnalyses) {
    }

    /**
     * Local Claude Code CLI used to review fix plans against the real code base.
     *
     * @param claudeExecutable explicit path; empty = find {@code claude} on PATH, ~/.local/bin, or the desktop app's bundled CLI
     * @param model            model alias or id; empty = the CLI's default
     * @param maxBudgetUsd     optional spend cap per review (API-key billing only)
     */
    public record Advisor(String claudeExecutable, String model, @Min(1) int maxTurns, @NotNull Duration timeout,
                          Double maxBudgetUsd) {
    }

    /**
     * Proving a step: the twin app (a generated Spring Boot app with the repository's library combination) and the
     * sandbox build (a disposable copy of the repository with the step applied, built with tests).
     *
     * @param jdkHomes   JDKs to build and run with; the smallest one at or above the project's Java release is used
     * @param workDir    where twins and sandbox copies are created (deleted after each run)
     */
    public record Verification(List<Path> jdkHomes, @NotNull Path workDir, @NotNull Duration buildTimeout,
                               @NotNull Duration startupTimeout) {
    }
}
