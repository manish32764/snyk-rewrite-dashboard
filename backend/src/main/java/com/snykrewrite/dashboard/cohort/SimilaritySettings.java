package com.snykrewrite.dashboard.cohort;

/**
 * How similarity between two repositories is calculated - every choice the team can change.
 * <pre>
 *   similarity = wVulns × J(open Snyk advisories) + wJars × J(vulnerable jars) + wPlatform × platform + wCode × J(code rules)
 *   platform   = bootShare × bootScore + (1 - bootShare) × javaScore     (bootShare = 1 when Java is not considered)
 * </pre>
 * Weights are normalised to sum to 1. J = Jaccard: shared ÷ all distinct.
 *
 * @param jarMatch          EXACT (2.13.3 ≠ 2.13.5), RELEASE_LINE (2.13.3 = 2.13.5, 2.13 ≠ 2.14), LIBRARY (any version)
 * @param includeJava       whether Java counts at all (Snyk findings do not depend on the JDK; the upgrade path does)
 * @param javaRule          DISTANCE (1 - |a - b| / 9), BAND (both below 17, or both 17+: the Spring Boot 3 gate), EXACT
 * @param bootShare         share of Spring Boot inside the platform part when Java is considered (0..1)
 * @param bootSameMajor     Spring Boot score for the same major but another minor line (2.3 vs 2.7); same line = 1
 * @param cohortThreshold   two groups merge into one cohort while their average similarity is at least this
 * @param separateBootMajors never put Spring Boot 2.x and 3.x (or 4.x) repositories in one cohort
 */
public record SimilaritySettings(double weightVulnerabilities, double weightJars, double weightPlatform, double weightCode,
                                 String jarMatch, boolean includeJava, String javaRule, double bootShare,
                                 double bootSameMajor, double cohortThreshold, boolean separateBootMajors) {

    public static final SimilaritySettings DEFAULTS = new SimilaritySettings(0.40, 0.20, 0.30, 0.10, "RELEASE_LINE",
            true, "DISTANCE", 0.6, 0.6, 0.42, true);

    /** Clamped, known options, weights summing to 1 (all zero falls back to the defaults). */
    public SimilaritySettings normalised() {
        double v = clamp(weightVulnerabilities);
        double j = clamp(weightJars);
        double p = clamp(weightPlatform);
        double c = clamp(weightCode);
        double sum = v + j + p + c;
        if (sum <= 0) {
            return DEFAULTS;
        }
        String match = switch (jarMatch == null ? "" : jarMatch) {
            case "EXACT", "LIBRARY" -> jarMatch;
            default -> "RELEASE_LINE";
        };
        String java = switch (javaRule == null ? "" : javaRule) {
            case "BAND", "EXACT" -> javaRule;
            default -> "DISTANCE";
        };
        return new SimilaritySettings(round(v / sum), round(j / sum), round(p / sum), round(c / sum), match, includeJava, java,
                clamp(bootShare), clamp(bootSameMajor), Math.max(0.05, Math.min(0.95, cohortThreshold)), separateBootMajors);
    }

    /** The formula in words, for the screens. */
    public String formula() {
        String jars = switch (jarMatch) {
            case "EXACT" -> "vulnerable jar@exact version";
            case "LIBRARY" -> "vulnerable library, any version";
            default -> "vulnerable jar@release line (2.13.3 = 2.13.5)";
        };
        String platform = includeJava
                ? String.format("platform (%.0f%% Spring Boot line, %.0f%% Java by %s)", bootShare * 100, (1 - bootShare) * 100,
                switch (javaRule) {
                    case "BAND" -> "band: below 17 vs 17+";
                    case "EXACT" -> "exact release";
                    default -> "distance 1 - |a-b|/9";
                })
                : "platform (Spring Boot line only - Java not considered)";
        return String.format("%.2f × Jaccard(open Snyk advisories) + %.2f × Jaccard(%s) + %.2f × %s + %.2f × Jaccard(Snyk Code rules)",
                weightVulnerabilities, weightJars, jars, weightPlatform, platform, weightCode);
    }

    private static double clamp(double v) {
        return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v));
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
