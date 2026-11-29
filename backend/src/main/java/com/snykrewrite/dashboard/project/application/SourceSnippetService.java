package com.snykrewrite.dashboard.project.application;

import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Reads a window of lines from a file inside a project's workspace, for the "where in your code" preview.
 * The path comes from the client, so it is confined to the workspace (no absolute paths, no "..", symlinks
 * resolved) and limited to source-like files and a bounded window.
 */
@Service
public class SourceSnippetService {

    private static final int MAX_CONTEXT = 30;
    private static final long MAX_FILE_BYTES = 2_000_000;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".java", ".kt", ".groovy", ".xml", ".gradle", ".kts",
            ".properties", ".yml", ".yaml");

    private final ProjectService projects;

    public SourceSnippetService(ProjectService projects) {
        this.projects = projects;
    }

    public record Snippet(String path, int startLine, int highlightLine, int totalLines, List<String> lines) {
    }

    public Snippet read(long projectId, String relativePath, int line, int context) {
        Project project = projects.get(projectId);
        Path root = projects.locateWorkspace(project)
                .orElseThrow(() -> new DomainRuleViolationException("The sources of " + project.getSlug()
                        + " were not found on disk; set the local path in the project's settings."));
        Path file = confine(root, relativePath);
        int window = Math.max(0, Math.min(MAX_CONTEXT, context));
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                throw new DomainRuleViolationException("File is too large to preview: " + relativePath);
            }
            List<String> all = readLines(file);
            int target = Math.max(1, Math.min(line, Math.max(1, all.size())));
            int from = Math.max(1, target - window);
            int to = Math.min(all.size(), target + window);
            return new Snippet(relativePath.replace('\\', '/'), from, target, all.size(),
                    all.isEmpty() ? List.of() : all.subList(from - 1, to));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path confine(Path root, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("path is required");
        }
        String lower = relativePath.toLowerCase();
        if (ALLOWED_EXTENSIONS.stream().noneMatch(lower::endsWith)) {
            throw new DomainRuleViolationException("Only source and build files can be previewed");
        }
        Path candidate = Path.of(relativePath);
        if (candidate.isAbsolute()) {
            throw new IllegalArgumentException("path must be relative to the project");
        }
        try {
            Path realRoot = root.toRealPath();
            Path resolved = realRoot.resolve(candidate).normalize();
            if (!resolved.startsWith(realRoot) || !Files.isRegularFile(resolved)) {
                throw new ResourceNotFoundException("File", relativePath);
            }
            Path real = resolved.toRealPath(); // follows symlinks; must still be inside the workspace
            if (!real.startsWith(realRoot)) {
                throw new ResourceNotFoundException("File", relativePath);
            }
            return real;
        } catch (IOException e) {
            throw new ResourceNotFoundException("File", relativePath);
        }
    }

    private static List<String> readLines(Path file) throws IOException {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (CharacterCodingException notUtf8) {
            return Files.readAllLines(file, StandardCharsets.ISO_8859_1);
        }
    }
}
