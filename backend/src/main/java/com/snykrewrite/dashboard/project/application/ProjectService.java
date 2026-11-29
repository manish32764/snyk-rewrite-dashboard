package com.snykrewrite.dashboard.project.application;

import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.project.domain.ProjectRepository;
import com.snykrewrite.dashboard.project.domain.ProjectSlug;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;

/** Application service for the project catalogue. */
@Service
public class ProjectService {

    private final ProjectRepository projects;
    private final DashboardProperties properties;
    private final Clock clock;

    public ProjectService(ProjectRepository projects, DashboardProperties properties, Clock clock) {
        this.projects = projects;
        this.properties = properties;
        this.clock = clock;
    }

    /** Idempotent: returns the existing project or registers a new one (safe under concurrent uploads). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Project findOrRegister(ProjectSlug slug, BuildTool detectedBuildTool) {
        Project project = projects.findBySlug(slug.value()).orElseGet(() -> {
            try {
                return projects.saveAndFlush(Project.register(slug, clock.instant()));
            } catch (DataIntegrityViolationException raced) {
                return projects.findBySlug(slug.value()).orElseThrow(() -> raced);
            }
        });
        project.enrich(detectedBuildTool, clock.instant());
        return project;
    }

    @Transactional(readOnly = true)
    public Project get(long id) {
        return projects.findById(id).orElseThrow(() -> new ResourceNotFoundException("Project", id));
    }

    @Transactional
    public Project configure(long id, String localPath, Integer javaRelease, BuildTool buildTool) {
        Project project = get(id);
        project.configure(localPath, javaRelease, buildTool, clock.instant());
        return projects.save(project);
    }

    @Transactional
    public Project planJava(long id, Integer release) {
        Project project = get(id);
        project.planJava(release, clock.instant());
        return projects.save(project);
    }

    @Transactional
    public void recordDetectedJavaRelease(long id, int release) {
        projects.findById(id).ifPresent(p -> p.recordDetectedJavaRelease(release, clock.instant()));
    }

    /**
     * Where the project's sources live: the explicit local path, else {@code <repos-root>/<owner>__<name>}.
     */
    public Optional<Path> locateWorkspace(Project project) {
        if (project.getLocalPath() != null) {
            Path explicit = Path.of(project.getLocalPath());
            return Files.isDirectory(explicit) ? Optional.of(explicit) : Optional.empty();
        }
        Path conventional = properties.compatibility().reposRoot().resolve(project.slug().folderName());
        return Files.isDirectory(conventional) ? Optional.of(conventional) : Optional.empty();
    }
}
