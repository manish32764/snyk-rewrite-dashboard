package com.snykrewrite.dashboard.ingestion.parsing;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.List;
import java.util.Objects;

/**
 * The single, source-independent shape every parser produces (anti-corruption layer between
 * vendor formats and the domain). Dependency findings carry a package; code findings carry a location.
 */
public record NormalizedFinding(
        String projectKey,
        IssueType type,
        String module,
        Severity severity,
        String title,
        String advisoryId,
        List<String> cveIds,
        List<String> cweIds,
        Double cvssScore,
        String advisoryUrl,
        PackageCoordinate pkg,
        String installedVersion,
        String recommendedVersion,
        List<String> fixedVersions,
        Boolean direct,
        String introducedThrough,
        String upgradePath,
        String ruleId,
        String filePath,
        Integer lineNumber) {

    public static final String ROOT_MODULE = "(root)";

    public NormalizedFinding {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(severity, "severity");
        module = module == null || module.isBlank() ? ROOT_MODULE : module.trim();
        title = title == null || title.isBlank() ? "Untitled finding" : title.trim();
        cveIds = cveIds == null ? List.of() : List.copyOf(cveIds);
        cweIds = cweIds == null ? List.of() : List.copyOf(cweIds);
        fixedVersions = fixedVersions == null ? List.of() : List.copyOf(fixedVersions);
        if (type == IssueType.DEPENDENCY && pkg == null) {
            throw new IllegalArgumentException("A dependency finding needs a package");
        }
    }

    public static Builder builder(IssueType type) {
        return new Builder(type);
    }

    public NormalizedFinding withProjectKey(String key) {
        return new NormalizedFinding(key, type, module, severity, title, advisoryId, cveIds, cweIds, cvssScore,
                advisoryUrl, pkg, installedVersion, recommendedVersion, fixedVersions, direct, introducedThrough,
                upgradePath, ruleId, filePath, lineNumber);
    }

    /** Fluent builder: findings have many optional attributes and parsers fill them incrementally. */
    public static final class Builder {
        private final IssueType type;
        private String projectKey;
        private String module;
        private Severity severity;
        private String title;
        private String advisoryId;
        private List<String> cveIds;
        private List<String> cweIds;
        private Double cvssScore;
        private String advisoryUrl;
        private PackageCoordinate pkg;
        private String installedVersion;
        private String recommendedVersion;
        private List<String> fixedVersions;
        private Boolean direct;
        private String introducedThrough;
        private String upgradePath;
        private String ruleId;
        private String filePath;
        private Integer lineNumber;

        private Builder(IssueType type) {
            this.type = type;
        }

        public Builder projectKey(String v) { this.projectKey = v; return this; }
        public Builder module(String v) { this.module = v; return this; }
        public Builder severity(Severity v) { this.severity = v; return this; }
        public Builder title(String v) { this.title = v; return this; }
        public Builder advisoryId(String v) { this.advisoryId = v; return this; }
        public Builder cveIds(List<String> v) { this.cveIds = v; return this; }
        public Builder cweIds(List<String> v) { this.cweIds = v; return this; }
        public Builder cvssScore(Double v) { this.cvssScore = v; return this; }
        public Builder advisoryUrl(String v) { this.advisoryUrl = v; return this; }
        public Builder pkg(PackageCoordinate v) { this.pkg = v; return this; }
        public Builder installedVersion(String v) { this.installedVersion = v; return this; }
        public Builder recommendedVersion(String v) { this.recommendedVersion = v; return this; }
        public Builder fixedVersions(List<String> v) { this.fixedVersions = v; return this; }
        public Builder direct(Boolean v) { this.direct = v; return this; }
        public Builder introducedThrough(String v) { this.introducedThrough = v; return this; }
        public Builder upgradePath(String v) { this.upgradePath = v; return this; }
        public Builder ruleId(String v) { this.ruleId = v; return this; }
        public Builder filePath(String v) { this.filePath = v; return this; }
        public Builder lineNumber(Integer v) { this.lineNumber = v; return this; }

        public NormalizedFinding build() {
            return new NormalizedFinding(projectKey, type, module, severity, title, advisoryId, cveIds, cweIds,
                    cvssScore, advisoryUrl, pkg, installedVersion, recommendedVersion, fixedVersions, direct,
                    introducedThrough, upgradePath, ruleId, filePath, lineNumber);
        }
    }
}
