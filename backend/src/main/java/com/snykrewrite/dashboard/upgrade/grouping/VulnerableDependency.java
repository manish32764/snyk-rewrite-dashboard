package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A jar installed in a repository with its open vulnerabilities.
 *
 * @param direct  declared in the repository's own build files (in at least one module)
 * @param modules modules in which the jar was reported
 */
public record VulnerableDependency(PackageCoordinate pkg, String installedVersion, boolean direct, Set<String> modules,
                                   List<VulnerableIssue> issues) {

    public VulnerableDependency {
        Objects.requireNonNull(pkg);
        Objects.requireNonNull(installedVersion);
        modules = Set.copyOf(modules);
        issues = List.copyOf(issues);
    }

    public String key() {
        return pkg.displayName();
    }
}
