package com.snykrewrite.dashboard.compatibility.bytecode;

import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Class-level dependency graph via {@code jdeps -verbose:class}. Two uses:
 * <ul>
 *   <li>who references a set of classes ({@code -e regex}) - finds consumers of removed API in other jars;</li>
 *   <li>which referenced classes cannot be found on a classpath ({@code -cp}, edges marked "not found").</li>
 * </ul>
 */
@Component
public class JdepsAnalyzer {

    private static final Pattern EDGE = Pattern.compile("^\\s+(\\S+)\\s+->\\s+(\\S+)\\s+(.+?)\\s*$");

    private final JdkToolRunner tools;

    public JdepsAnalyzer(JdkToolRunner tools) {
        this.tools = tools;
    }

    /** @param target where the edge's target was found: a jar name, a JDK module, or "not found" */
    public record ClassEdge(String fromClass, String toClass, String target) {
        public boolean isMissing() {
            return "not found".equals(target);
        }
    }

    /** Edges from {@code container} to any class matching {@code targetRegex}. */
    public List<ClassEdge> referencesTo(Path container, String targetRegex, String multiRelease) {
        List<String> args = new ArrayList<>(List.of("-verbose:class", "--multi-release", multiRelease,
                "-e", targetRegex, container.toString()));
        return parse(tools.run("jdeps", args).out());
    }

    /** Edges of {@code container} whose target class is absent from {@code classpath} and the running JDK. */
    public List<ClassEdge> missingReferences(Path container, Collection<Path> classpath, String multiRelease) {
        List<String> args = new ArrayList<>(List.of("-verbose:class", "--multi-release", multiRelease));
        if (!classpath.isEmpty()) {
            args.add("-cp");
            args.add(classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator)));
        }
        args.add(container.toString());
        return parse(tools.run("jdeps", args).out()).stream().filter(ClassEdge::isMissing).toList();
    }

    /** Regex matching exactly the given binary class names (and their nested classes). */
    public static String regexFor(Collection<String> classNames) {
        return classNames.stream()
                .map(Pattern::quote)
                .collect(Collectors.joining("|", "^(", ")(\\$.*)?$"));
    }

    static List<ClassEdge> parse(String output) {
        List<ClassEdge> edges = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher m = EDGE.matcher(line);
            if (m.matches()) {
                edges.add(new ClassEdge(m.group(1), m.group(2), m.group(3)));
            }
        }
        return edges;
    }
}
