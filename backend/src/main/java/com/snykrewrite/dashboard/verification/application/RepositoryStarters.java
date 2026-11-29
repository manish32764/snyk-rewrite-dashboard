package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.compatibility.workspace.WorkspaceFiles;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which Spring Boot starters a repository declares (in any module's build file). This is its "library footprint":
 * a reference app covers a repository only when it contains every starter the repository uses.
 */
@Component
class RepositoryStarters {

    private static final Pattern DEPENDENCY = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL);
    private static final Pattern GROUP = Pattern.compile("<groupId>\\s*([^<\\s]+)\\s*</groupId>");
    private static final Pattern ARTIFACT = Pattern.compile("<artifactId>\\s*(spring-boot-starter[a-z0-9\\-]*)\\s*</artifactId>");
    private static final Pattern GRADLE = Pattern.compile("org\\.springframework\\.boot:(spring-boot-starter[a-z0-9\\-]*)");

    /** Container starters decide the web server; the rest are not part of the runtime footprint. */
    static final Set<String> NOT_FOOTPRINT = Set.of("spring-boot-starter", "spring-boot-starter-parent", "spring-boot-starters",
            "spring-boot-starter-test", "spring-boot-starter-test-classic", "spring-boot-starter-webmvc-test",
            "spring-boot-starter-jackson-test", "spring-boot-starter-logging", "spring-boot-starter-log4j2",
            "spring-boot-starter-tomcat", "spring-boot-starter-jetty", "spring-boot-starter-undertow",
            "spring-boot-starter-web", "spring-boot-starter-webmvc", "spring-boot-starter-reactor-netty");

    private final Map<Path, Set<String>> cache = new ConcurrentHashMap<>();

    /** All Boot starters declared anywhere in the workspace (cached: build files rarely change). */
    Set<String> of(Path workspace) {
        return cache.computeIfAbsent(workspace.toAbsolutePath().normalize(), RepositoryStarters::scan);
    }

    static String container(Set<String> starters) {
        return starters.contains("spring-boot-starter-undertow") ? "undertow"
                : starters.contains("spring-boot-starter-jetty") ? "jetty" : "tomcat";
    }

    private static Set<String> scan(Path workspace) {
        Set<String> out = new TreeSet<>();
        for (Path file : WorkspaceFiles.find(workspace, p -> {
            String n = p.getFileName().toString();
            return n.equals("pom.xml") || n.equals("build.gradle") || n.equals("build.gradle.kts");
        })) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (file.getFileName().toString().equals("pom.xml")) {
                    Matcher d = DEPENDENCY.matcher(text);
                    while (d.find()) {
                        Matcher g = GROUP.matcher(d.group(1));
                        Matcher a = ARTIFACT.matcher(d.group(1));
                        if (g.find() && "org.springframework.boot".equals(g.group(1)) && a.find()) {
                            out.add(a.group(1));
                        }
                    }
                } else {
                    Matcher m = GRADLE.matcher(text);
                    while (m.find()) {
                        out.add(m.group(1));
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // unreadable build file: contributes nothing
            }
        }
        return Set.copyOf(out);
    }
}
