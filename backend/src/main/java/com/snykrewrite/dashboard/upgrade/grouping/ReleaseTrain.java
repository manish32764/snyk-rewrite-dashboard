package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A family of jars released together under one version number (Spring Framework, Netty, Jackson...). Teams move a
 * whole train at once - one property or BOM import - never one jar of it.
 *
 * @param groupIds      Maven groupIds that belong to the train (exact match)
 * @param excluded      artifactIds in those groups that are versioned separately (e.g. netty-tcnative)
 * @param bom           BOM to import for the train, {@code group:artifact}, or null
 * @param bootProperty  Spring Boot property that controls the train's version, or null when Boot does not manage it
 * @param inferred      true when not a known train but several jars of one groupId share a version in the repo
 */
public record ReleaseTrain(String id, String displayName, List<String> groupIds, Pattern excluded, String bom,
                           String bootProperty, boolean inferred) {

    public ReleaseTrain {
        groupIds = List.copyOf(groupIds);
    }

    public boolean contains(PackageCoordinate pkg) {
        return groupIds.contains(pkg.namespace()) && (excluded == null || !excluded.matcher(pkg.name()).matches());
    }

    /** How a team changes the version of the whole train in a Maven build. */
    public String howTo(String version, boolean bootManaged) {
        if (bootManaged && bootProperty != null) {
            return "<properties><" + bootProperty + ">" + version + "</" + bootProperty + "></properties>";
        }
        if (bom != null) {
            String[] ga = bom.split(":");
            return "<dependencyManagement> import " + ga[0] + ":" + ga[1] + ":" + version + " (type pom, scope import)";
        }
        return "set every " + String.join(" / ", groupIds) + " dependency to " + version + " (one shared version property)";
    }
}
