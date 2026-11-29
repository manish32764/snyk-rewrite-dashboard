package com.snykrewrite.dashboard.project.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Natural key of a project: {@code owner/name} as on GitHub. Accepts the folder form {@code owner__name}
 * used on disk and GitHub URLs, so reports, folders and URLs all converge on the same project.
 */
public record ProjectSlug(String value) {

    private static final Pattern GITHUB_URL = Pattern.compile("github\\.com/([^/\\s]+)/([^/\\s?#]+)");
    private static final Pattern FILE_NAME = Pattern.compile(
            "^([A-Za-z0-9_.-]+?)__([A-Za-z0-9_.-]+?)"
                    + "(?:[_-](?:snyk|report|vulns?|vulnerabilities|scan|results?|sarif|dependencies|code)(?:[_.-].*)?)?"
                    + "(?:\\.[A-Za-z0-9]+)*$",
            Pattern.CASE_INSENSITIVE);

    public ProjectSlug {
        Objects.requireNonNull(value, "value");
        value = value.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Project slug must not be blank");
        }
    }

    public static ProjectSlug of(String raw) {
        String text = raw.trim();
        Matcher url = GITHUB_URL.matcher(text);
        if (url.find()) {
            return new ProjectSlug(url.group(1) + "/" + stripGitSuffix(url.group(2)));
        }
        if (!text.contains("/") && text.contains("__")) {
            text = text.replaceFirst("__", "/");
        }
        return new ProjectSlug(text);
    }

    /** Derives a slug from names such as {@code 1024-lab__smart-admin_Snyk_Report.xlsx}. */
    public static Optional<ProjectSlug> fromFileName(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        Matcher m = FILE_NAME.matcher(fileName.trim());
        return m.matches() ? Optional.of(new ProjectSlug(m.group(1) + "/" + m.group(2))) : Optional.empty();
    }

    /** {@code owner__name}: the folder layout used by the repository checkout script. */
    public String folderName() {
        return value.replace("/", "__");
    }

    public String displayName() {
        int slash = value.indexOf('/');
        return slash >= 0 ? value.substring(slash + 1) : value;
    }

    public Optional<String> githubUrl() {
        return value.matches("[^/\\s]+/[^/\\s]+")
                ? Optional.of("https://github.com/" + value)
                : Optional.empty();
    }

    private static String stripGitSuffix(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".git") ? name.substring(0, name.length() - 4) : name;
    }

    @Override
    public String toString() {
        return value;
    }
}
