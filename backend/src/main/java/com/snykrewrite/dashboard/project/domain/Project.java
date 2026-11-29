package com.snykrewrite.dashboard.project.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;

/** Aggregate root for a scanned repository. State changes go through intention-revealing methods. */
@Entity
@Table(name = "project")
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
    private String slug;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "source_url")
    private String sourceUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "build_tool", nullable = false)
    private BuildTool buildTool = BuildTool.UNKNOWN;

    @Column(name = "java_release")
    private Short javaRelease;

    @Column(name = "target_java_release")
    private Short targetJavaRelease;

    @Column(name = "local_path")
    private String localPath;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private int rowVersion;

    protected Project() {
        // JPA
    }

    private Project(ProjectSlug slug, Instant now) {
        this.slug = slug.value();
        this.displayName = slug.displayName();
        this.sourceUrl = slug.githubUrl().orElse(null);
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Project register(ProjectSlug slug, Instant now) {
        return new Project(Objects.requireNonNull(slug), now);
    }

    /** Fills in facts learnt from a report without overwriting values a user set explicitly. */
    public void enrich(BuildTool detectedBuildTool, Instant now) {
        if (buildTool == BuildTool.UNKNOWN && detectedBuildTool != null && detectedBuildTool != BuildTool.UNKNOWN) {
            this.buildTool = detectedBuildTool;
            this.updatedAt = now;
        }
    }

    public void configure(String localPath, Integer javaRelease, BuildTool buildTool, Instant now) {
        this.localPath = localPath == null || localPath.isBlank() ? null : localPath.trim();
        this.javaRelease = javaRelease == null ? null : javaRelease.shortValue();
        if (buildTool != null) {
            this.buildTool = buildTool;
        }
        this.updatedAt = now;
    }

    /** The Java release the team decided to move to; null clears the decision. */
    public void planJava(Integer release, Instant now) {
        this.targetJavaRelease = release == null ? null : release.shortValue();
        this.updatedAt = now;
    }

    public Integer getTargetJavaRelease() {
        return targetJavaRelease == null ? null : targetJavaRelease.intValue();
    }

    /** The Java the code will run on once the plan lands: the decided target, else today's release. */
    public Integer plannedJavaRelease() {
        Integer now = getJavaRelease();
        Integer target = getTargetJavaRelease();
        return target == null ? now : now == null ? target : Integer.valueOf(Math.max(now, target));
    }

    public void recordDetectedJavaRelease(int release, Instant now) {
        if (javaRelease == null) {
            this.javaRelease = (short) release;
            this.updatedAt = now;
        }
    }

    public ProjectSlug slug() {
        return new ProjectSlug(slug);
    }

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public BuildTool getBuildTool() {
        return buildTool;
    }

    public Integer getJavaRelease() {
        return javaRelease == null ? null : javaRelease.intValue();
    }

    public String getLocalPath() {
        return localPath;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
