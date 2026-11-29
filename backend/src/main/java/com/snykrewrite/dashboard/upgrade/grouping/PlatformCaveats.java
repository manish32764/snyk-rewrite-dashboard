package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;

import java.util.List;
import java.util.Map;

/**
 * Facts learned by proving combinations in reference apps - things a version number alone does not tell, which a
 * plan must carry along with the upgrade so it does not break production.
 */
public final class PlatformCaveats {

    /** A setting that must accompany an override, with the reason. */
    public record Companion(String property, String value, String note) {
    }

    private PlatformCaveats() {
    }

    /**
     * Companion settings for a Boot-property override. Undertow 2.2 patches from 2.2.25 on cap request bodies
     * (including multipart uploads) at 2 MB unless {@code server.undertow.max-http-post-size} is set; Spring's
     * {@code spring.servlet.multipart.*} limits do not lift it. Verified: Boot 2.6.15 with Undertow 2.2.24 accepts a
     * 5 MB upload, with 2.2.39 it answers 400 until the property is set.
     */
    public static List<Companion> companions(String bootProperty, String version) {
        if ("undertow.version".equals(bootProperty)) {
            ArtifactVersion v = ArtifactVersion.of(version);
            if (v.major() == 2 && v.minor() == 2 && !ArtifactVersion.of("2.2.25.Final").isNewerThan(v)) {
                return List.of(new Companion("server.undertow.max-http-post-size", "12MB",
                        "Undertow " + version + " rejects request bodies over 2 MB (uploads fail with 400) unless "
                                + "server.undertow.max-http-post-size is set: set it to at least your largest upload."));
            }
        }
        return List.of();
    }

    /** Why a Spring Boot release cannot run a repository's web server, or null when it can. */
    public static String unsupportedServer(String container, Map<String, String> managedByBoot) {
        if (managedByBoot.isEmpty() || "tomcat".equals(container)) {
            return null;
        }
        return managedByBoot.containsKey("org.springframework.boot:spring-boot-starter-" + container) ? null
                : "This Spring Boot release no longer supports " + Character.toUpperCase(container.charAt(0)) + container.substring(1)
                + ": switch the repository's web server to Tomcat or Jetty before this upgrade.";
    }
}
