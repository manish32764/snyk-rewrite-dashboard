package com.snykrewrite.dashboard.compatibility.workspace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** File walking that skips build output, VCS and dependency folders. */
public final class WorkspaceFiles {

    private static final Set<String> ALWAYS_SKIPPED = Set.of(".git", ".idea", ".gradle", ".mvn", "node_modules", ".svn");
    /** Skipped only next to a build file, so a source package named e.g. "build" is still scanned. */
    private static final Set<String> BUILD_OUTPUT = Set.of("target", "build", "out", "bin");

    private WorkspaceFiles() {
    }

    public static List<Path> find(Path root, Predicate<Path> fileFilter) {
        List<Path> found = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String name = dir.getFileName().toString();
                    boolean skip = ALWAYS_SKIPPED.contains(name)
                            || BUILD_OUTPUT.contains(name) && isModuleRoot(dir.getParent());
                    return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (fileFilter.test(file)) {
                        found.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return found;
    }

    private static boolean isModuleRoot(Path dir) {
        return dir != null && (Files.exists(dir.resolve("pom.xml")) || Files.exists(dir.resolve("build.gradle"))
                || Files.exists(dir.resolve("build.gradle.kts")));
    }

    /** Compiled first-party classes left by a previous build (target/classes, build/classes/java/main). */
    static List<Path> compiledClassDirectories(Path root) {
        List<Path> dirs = new ArrayList<>();
        try (var stream = Files.walk(root, 8)) {
            stream.filter(Files::isDirectory)
                    .filter(d -> d.endsWith(Path.of("target", "classes")) || d.endsWith(Path.of("build", "classes", "java", "main")))
                    .filter(d -> !d.toString().contains("node_modules"))
                    .forEach(dirs::add);
        } catch (IOException e) {
            return List.of();
        }
        return dirs;
    }
}
