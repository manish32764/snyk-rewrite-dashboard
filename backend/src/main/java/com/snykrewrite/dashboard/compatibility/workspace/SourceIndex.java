package com.snykrewrite.dashboard.compatibility.workspace;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Lexical index of first-party sources (Java/Kotlin/Groovy). It is deliberately not a compiler: it answers
 * "which files can see class X and mention member m" well enough to point a human at the right lines. Precise
 * answers come from bytecode when compiled classes are available.
 */
public final class SourceIndex {

    private final Path root;
    private final List<SourceFile> files;
    private final Set<String> firstPartyPackages;

    SourceIndex(Path root, List<SourceFile> files) {
        this.root = root;
        this.files = List.copyOf(files);
        this.firstPartyPackages = files.stream().map(SourceFile::packageName).filter(p -> !p.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Facts extracted from one source file. */
    public record SourceFile(Path path, String packageName, Set<String> imports, Set<String> wildcardImports,
                             Set<String> staticImports, String text) {

        int lineOf(int offset) {
            int line = 1;
            for (int i = 0; i < offset && i < text.length(); i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
            }
            return line;
        }
    }

    public record Usage(String file, int line, String evidence) {
    }

    public int fileCount() {
        return files.size();
    }

    public Set<String> firstPartyPackages() {
        return firstPartyPackages;
    }

    /** Files that can refer to {@code binaryName} (a.b.C or a.b.C$Inner) and do mention it. */
    public List<Usage> classUsages(String binaryName) {
        ClassName name = ClassName.of(binaryName);
        return files.stream()
                .map(f -> firstMention(f, name))
                .flatMap(Optional::stream)
                .toList();
    }

    /**
     * Files that can see {@code binaryName} and appear to use {@code member}: a call {@code .name(} or
     * {@code name(} (static import), a method reference {@code ::name}, a field access {@code .name}, or for
     * constructors {@code new Simple(}.
     */
    public List<Usage> memberUsages(String binaryName, String member, boolean constructor, boolean field) {
        ClassName name = ClassName.of(binaryName);
        Pattern pattern = constructor
                ? Pattern.compile("\\bnew\\s+(?:[\\w.]+\\.)?" + Pattern.quote(name.simple()) + "\\s*[(<]")
                : field
                ? Pattern.compile("\\." + Pattern.quote(member) + "\\b(?!\\s*\\()")
                : Pattern.compile("(?:\\.|::|\\b)" + Pattern.quote(member) + "\\s*\\(|::" + Pattern.quote(member) + "\\b");
        return files.stream()
                .filter(f -> firstMention(f, name).isPresent())
                .map(f -> {
                    Matcher m = pattern.matcher(f.text());
                    return m.find() ? Optional.of(new Usage(relative(f), f.lineOf(m.start()), m.group().trim()))
                            : Optional.<Usage>empty();
                })
                .flatMap(Optional::stream)
                .toList();
    }

    /** How many first-party files import anything from {@code packages}, with the first {@code limit} imports found. */
    public record PackageUsage(int files, List<Usage> samples) {
    }

    public PackageUsage packageUsages(Set<String> packages, int limit) {
        int count = 0;
        List<Usage> samples = new java.util.ArrayList<>();
        for (SourceFile f : files) {
            if (packages.contains(f.packageName())) {
                continue; // a shaded or vendored copy inside the repository is first party
            }
            String hit = Stream.of(f.imports().stream(), f.staticImports().stream(),
                            f.wildcardImports().stream().map(w -> w + ".*"))
                    .flatMap(s -> s)
                    .filter(i -> inPackages(i, packages))
                    .sorted()
                    .findFirst().orElse(null);
            if (hit == null) {
                continue;
            }
            count++;
            if (samples.size() < limit) {
                String needle = hit.endsWith(".*") ? hit.substring(0, hit.length() - 2) : hit;
                int at = Math.max(0, f.text().indexOf(needle));
                samples.add(new Usage(relative(f), f.lineOf(at), "import " + hit));
            }
        }
        return new PackageUsage(count, samples);
    }

    private static boolean inPackages(String imported, Set<String> packages) {
        String name = imported.endsWith(".*") ? imported.substring(0, imported.length() - 2) : imported;
        // Walk outwards: a.b.C.Inner, a.b.C, a.b - the first that is a package of the jar wins.
        for (int dot = name.length(); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            if (packages.contains(name.substring(0, dot))) {
                return true;
            }
        }
        return false;
    }

    /** External (not first-party, not JDK) imported packages with how many files import from each. */
    public Map<String, Long> externalImportedPackages() {
        return files.stream()
                .flatMap(f -> f.imports().stream().map(ClassName::packageOfImport))
                .filter(p -> !p.isEmpty() && !isJdk(p) && !isFirstParty(p))
                .collect(Collectors.groupingBy(p -> p, TreeMap::new, Collectors.counting()));
    }

    public boolean isFirstParty(String packageName) {
        return firstPartyPackages.contains(packageName);
    }

    private Optional<Usage> firstMention(SourceFile f, ClassName name) {
        boolean visible = f.imports().contains(name.canonical())
                || f.imports().contains(name.outerCanonical())
                || f.wildcardImports().contains(name.packageName())
                || f.staticImports().stream().anyMatch(s -> s.startsWith(name.canonical() + ".") || s.equals(name.canonical()))
                || f.packageName().equals(name.packageName());
        if (visible) {
            Matcher m = name.simpleReference().matcher(f.text());
            if (m.find()) {
                return Optional.of(new Usage(relative(f), f.lineOf(m.start()), m.group().trim()));
            }
        }
        int fq = f.text().indexOf(name.canonical());
        return fq >= 0 ? Optional.of(new Usage(relative(f), f.lineOf(fq), name.canonical())) : Optional.empty();
    }

    private String relative(SourceFile f) {
        return root.relativize(f.path()).toString().replace('\\', '/');
    }

    private static boolean isJdk(String pkg) {
        return pkg.startsWith("java.") || pkg.startsWith("javax.annotation.processing") || pkg.startsWith("jdk.")
                || pkg.startsWith("sun.") || pkg.startsWith("com.sun.") || pkg.startsWith("kotlin.");
    }

    /** Helper view of a binary class name in source terms. */
    record ClassName(String canonical, String packageName, String simple, String outerCanonical) {

        static ClassName of(String binary) {
            String canonical = binary.replace('$', '.');
            int lastDot = binary.lastIndexOf('.');
            String pkg = lastDot < 0 ? "" : binary.substring(0, lastDot);
            String nested = binary.substring(lastDot + 1);
            String simple = nested.substring(nested.lastIndexOf('$') + 1);
            String outer = nested.contains("$") ? pkg + "." + nested.substring(0, nested.indexOf('$')) : canonical;
            return new ClassName(canonical, pkg, simple, outer);
        }

        Pattern simpleReference() {
            return Pattern.compile("(?<![\\w.])" + Pattern.quote(simple) + "\\b");
        }

        static String packageOfImport(String importedClass) {
            int dot = importedClass.lastIndexOf('.');
            return dot < 0 ? "" : importedClass.substring(0, dot);
        }
    }

    static Set<String> packagesOf(Collection<String> classNames) {
        return classNames.stream().map(c -> ClassName.of(c).packageName()).collect(Collectors.toSet());
    }
}
