package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup.Kind;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup.Step;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class UpgradeGrouperTest {

    private final AtomicLong ids = new AtomicLong();

    private VulnerableIssue own(Severity s, String... fixed) {
        return new VulnerableIssue(ids.incrementAndGet(), s, List.of(fixed), null, null, null, null);
    }

    private VulnerableIssue via(Severity s, String parent, String parentVersion, String parentFix, String... fixed) {
        return new VulnerableIssue(ids.incrementAndGet(), s, List.of(fixed), null, parent, parentVersion, parentFix);
    }

    private static VulnerableDependency dep(String coordinate, String version, boolean direct, VulnerableIssue... issues) {
        String[] ga = coordinate.split(":");
        return new VulnerableDependency(PackageCoordinate.maven(ga[0], ga[1]), version, direct, Set.of("(root)"), List.of(issues));
    }

    @Test
    void releaseTrainMovesTogetherToOneVersionThatFixesEveryJar() {
        var result = new UpgradeGrouper(PlatformBom.NONE).group(List.of(
                dep("io.netty:netty-codec-http", "4.1.49.Final", true, own(Severity.HIGH, "4.1.108.Final")),
                dep("io.netty:netty-handler", "4.1.49.Final", false, own(Severity.CRITICAL, "4.1.118")),
                dep("io.netty:netty-common", "4.1.49.Final", false, own(Severity.MEDIUM, "4.1.100.Final"))));

        assertThat(result.groups()).hasSize(1);
        UpgradeGroup netty = result.groups().getFirst();
        assertThat(netty.kind()).isEqualTo(Kind.RELEASE_TRAIN);
        assertThat(netty.toVersion()).isEqualTo("4.1.118.Final");
        assertThat(netty.members()).hasSize(3).allMatch(m -> "4.1.118.Final".equals(m.toVersion()));
        assertThat(netty.how()).contains("io.netty:netty-bom:4.1.118.Final");
        assertThat(netty.fixes().total()).isEqualTo(3);
    }

    @Test
    void springBootBumpFixesManagedJarsThenOverridesThenNextMajor() {
        PlatformBom boot = new PlatformBom() {
            @Override
            public List<String> candidatesAfter(String current) {
                return List.of("2.7.18", "3.5.14");
            }

            @Override
            public Map<String, String> managedVersions(String release) {
                return release.startsWith("2.")
                        ? Map.of("com.fasterxml.jackson.core:jackson-databind", "2.13.5", "org.springframework:spring-web", "5.3.31",
                        "org.springframework.security:spring-security-web", "5.7.11")
                        : Map.of("com.fasterxml.jackson.core:jackson-databind", "2.19.2", "org.springframework:spring-web", "6.2.12",
                        "org.springframework.security:spring-security-web", "6.5.6");
            }
        };
        var result = new UpgradeGrouper(boot).group(List.of(
                dep("org.springframework.boot:spring-boot", "2.3.7.RELEASE", false, own(Severity.MEDIUM, "2.5.12")),
                dep("com.fasterxml.jackson.core:jackson-databind", "2.11.3", false, own(Severity.CRITICAL, "2.12.7.1", "2.13.4.2")),
                dep("org.springframework:spring-web", "5.2.12.RELEASE", false, own(Severity.HIGH, "5.3.33", "6.1.5")),
                dep("org.springframework.security:spring-security-web", "5.3.6.RELEASE", false, own(Severity.HIGH, "6.1.0"))));

        assertThat(result.groups()).extracting(UpgradeGroup::kind, UpgradeGroup::step, UpgradeGroup::toVersion).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Kind.SPRING_BOOT, Step.IN_LINE, "2.7.18"),
                org.assertj.core.groups.Tuple.tuple(Kind.BOOT_PROPERTY, Step.IN_LINE, "5.3.33"),
                org.assertj.core.groups.Tuple.tuple(Kind.SPRING_BOOT, Step.NEXT_MAJOR, "3.5.14"));
        UpgradeGroup line = result.groups().get(0);
        assertThat(line.members()).extracting(UpgradeGroup.Member::packageName)
                .containsExactlyInAnyOrder("org.springframework.boot:spring-boot", "com.fasterxml.jackson.core:jackson-databind");
        assertThat(result.groups().get(1).how()).contains("<spring-framework.version>5.3.33</spring-framework.version>");
        assertThat(result.groups().get(1).prerequisite()).isEqualTo(line.id());
        UpgradeGroup major = result.groups().get(2);
        assertThat(major.prerequisite()).isEqualTo(line.id());
        assertThat(major.requiredJava()).isEqualTo(17);
        assertThat(major.jakarta()).isTrue();
        assertThat(result.noFix()).isEmpty();
    }

    @Test
    void transitiveJarsAreFixedThroughTheirParentBeforeAnyPin() {
        var result = new UpgradeGrouper(PlatformBom.NONE).group(List.of(
                dep("org.yaml:snakeyaml", "1.26", false, via(Severity.HIGH, "com.acme:client", "1.0", "1.4", "2.0")),
                dep("org.yaml:snakeyaml-engine", "2.1", false, via(Severity.MEDIUM, "com.acme:client", "1.0", "1.2")),
                dep("com.thoughtworks.xstream:xstream", "1.4.18", false, via(Severity.HIGH, "com.acme:legacy", "3.0", null, "1.4.21")),
                dep("com.example:abandoned", "0.9", false, own(Severity.LOW))));

        assertThat(result.groups()).extracting(UpgradeGroup::kind, UpgradeGroup::lead, UpgradeGroup::toVersion).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Kind.PARENT_UPGRADE, "com.acme:client", "1.4"),
                org.assertj.core.groups.Tuple.tuple(Kind.VERSION_PIN, "com.thoughtworks.xstream:xstream", "1.4.21"));
        assertThat(result.groups().getFirst().members()).hasSize(2).allMatch(m -> m.toVersion() == null);
        assertThat(result.groups().getFirst().action()).startsWith("Upgrade client to 1.4");
        assertThat(result.noFix()).extracting(UpgradeGrouper.Unfixed::packageName).containsExactly("com.example:abandoned");
    }

    @Test
    void aLineFixAndALaterMajorBecomeOneChangeToTheMajor() {
        // 5.7.13 fixes one issue on today's line, 6.5.9 fixes both: one library, one version - straight to 6.5.9.
        var result = new UpgradeGrouper(PlatformBom.NONE).group(List.of(
                dep("org.springframework.security:spring-security-core", "5.3.6.RELEASE", true,
                        own(Severity.HIGH, "5.7.13", "5.8.15", "6.2.7"), own(Severity.CRITICAL, "6.5.9"))));

        assertThat(result.groups()).extracting(UpgradeGroup::step, UpgradeGroup::fromVersion, UpgradeGroup::toVersion)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(Step.NEXT_MAJOR, "5.3.6.RELEASE", "6.5.9"));
        assertThat(result.groups().getFirst().fixes().total()).isEqualTo(2);
        assertThat(result.groups().getFirst().notes()).anyMatch(n -> n.startsWith("One change for this library"));
    }

    @Test
    void fixedInListsRespectMaintainedLines() {
        VulnerableIssue issue = own(Severity.HIGH, "5.7.13", "5.8.15", "6.2.7");
        assertThat(FixCoverage.fixedAt(issue, "5.7.20")).isTrue();
        assertThat(FixCoverage.fixedAt(issue, "5.7.5")).isFalse();
        assertThat(FixCoverage.fixedAt(issue, "6.0.3")).isFalse(); // 6.0 never received the fix
        assertThat(FixCoverage.fixedAt(issue, "6.3.0")).isTrue();  // newer than every listed line
    }

    private static PlatformBom boot27and35() {
        return new PlatformBom() {
            @Override
            public List<String> candidatesAfter(String current) {
                return List.of("2.7.18", "3.5.14");
            }

            @Override
            public Map<String, String> managedVersions(String release) {
                return release.startsWith("2.")
                        ? Map.of("org.springframework:spring-web", "5.3.31", "org.apache.tomcat.embed:tomcat-embed-core", "9.0.83")
                        : Map.of("org.springframework:spring-web", "6.2.12", "org.apache.tomcat.embed:tomcat-embed-core", "10.1.40");
            }
        };
    }

    private List<VulnerableDependency> bootTwoRepo() {
        return List.of(
                dep("org.springframework.boot:spring-boot", "2.7.10", false, own(Severity.MEDIUM, "2.7.18")),
                dep("org.springframework:spring-web", "5.3.27", false, own(Severity.HIGH, "6.1.5")),
                dep("org.apache.tomcat.embed:tomcat-embed-core", "9.0.75", false, own(Severity.HIGH, "9.0.98", "10.1.34")));
    }

    @Test
    void stayingOnJava8NeverSuggestsWhatNeedsJava17() {
        var result = new UpgradeGrouper(boot27and35()).group(bootTwoRepo(), new Constraints(8, null, false));

        assertThat(result.groups()).extracting(UpgradeGroup::kind, UpgradeGroup::toVersion).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Kind.SPRING_BOOT, "2.7.18"),
                org.assertj.core.groups.Tuple.tuple(Kind.BOOT_PROPERTY, "9.0.98"));
        // spring-web 6 needs Java 17 and Boot 3: left open, not moved on its own under Boot 2.
        assertThat(result.noFix()).extracting(UpgradeGrouper.Unfixed::packageName).containsExactly("org.springframework:spring-web");
    }

    @Test
    void stayingOnTheBootVersionStillPatchesWhatItShips() {
        var result = new UpgradeGrouper(boot27and35()).group(bootTwoRepo(), new Constraints(17, Constraints.STAY, false));

        assertThat(result.groups()).noneMatch(g -> g.kind() == Kind.SPRING_BOOT);
        assertThat(result.groups()).filteredOn(g -> g.kind() == Kind.BOOT_PROPERTY)
                .extracting(UpgradeGroup::toVersion).containsExactly("9.0.98");
    }

    /** A repository that publishes exactly these versions per coordinate, resolving qualifiers like Maven Central. */
    private static ArtifactVersions central(java.util.Map<String, List<String>> published) {
        return new ArtifactVersions() {
            @Override
            public boolean published(String coordinate, String version) {
                return published.getOrDefault(coordinate, List.of()).contains(version);
            }

            @Override
            public java.util.Optional<String> resolve(String coordinate, String version) {
                return published.getOrDefault(coordinate, List.of()).stream()
                        .filter(v -> v.equals(version) || v.startsWith(version + ".") && !Character.isDigit(v.charAt(version.length() + 1)))
                        .findFirst();
            }
        };
    }

    @Test
    void oneLibraryGetsOneVersionNeverTwo() {
        // spring-boot-admin-server has its own vulnerability (fixed in 4.1.2) and brings a vulnerable jar
        // that its 2.0.0 already fixes: one row, the highest version, fixing both.
        VulnerableIssue own = own(Severity.HIGH, "4.1.2");
        VulnerableIssue viaAdmin = via(Severity.HIGH, "de.codecentric:spring-boot-admin-server", "1.5.7", "2.0.0", "2.5.6");
        var repo = List.of(dep("de.codecentric:spring-boot-admin-server", "1.5.7", true, own),
                dep("commons-io:commons-io", "2.5", false, viaAdmin));
        var result = new UpgradeGrouper(PlatformBom.NONE).group(repo);

        assertThat(result.groups()).filteredOn(g -> g.lead().equals("de.codecentric:spring-boot-admin-server"))
                .singleElement().satisfies(g -> {
                    assertThat(g.toVersion()).isEqualTo("4.1.2");
                    assertThat(g.fromVersion()).isEqualTo("1.5.7");
                    assertThat(g.fixes().total()).isEqualTo(2);
                });
    }

    @Test
    void springCloudMovesAsOneReleaseMadeForTheChosenBoot() {
        SpringCloudReleases cloud = new SpringCloudReleases() {
            @Override
            public java.util.Optional<Release> forBoot(String bootVersion) {
                return bootVersion.startsWith("3.5")
                        ? java.util.Optional.of(new Release("2025.0.3", "3.5.15", java.util.Map.of(
                                "org.springframework.cloud:spring-cloud-starter-netflix-eureka-client", "4.3.3",
                                "org.springframework.cloud:spring-cloud-starter-config", "4.3.4")))
                        : java.util.Optional.empty();
            }

            @Override
            public boolean known() {
                return true;
            }
        };
        VulnerableIssue viaEureka = via(Severity.CRITICAL,
                "org.springframework.cloud:spring-cloud-starter-netflix-eureka-client", "3.1.0", "4.1.1", "1.4.20");
        VulnerableIssue viaConfig = via(Severity.HIGH,
                "org.springframework.cloud:spring-cloud-starter-config", "3.1.0", "3.1.9", "1.78");
        var repo = List.of(
                dep("org.springframework.boot:spring-boot", "2.7.10", false, own(Severity.MEDIUM, "2.7.18"), own(Severity.HIGH, "3.5.14")),
                dep("com.thoughtworks.xstream:xstream", "1.4.10", false, viaEureka),
                dep("org.bouncycastle:bcprov-jdk18on", "1.70", false, viaConfig));
        var result = new UpgradeGrouper(boot27and35(), ArtifactVersions.ANY, cloud).group(repo, new Constraints(17, "3.5.14", false));

        // No starter-by-starter upgrade to versions made for other Boot lines: one Spring Cloud release.
        assertThat(result.groups()).noneMatch(g -> g.kind() == Kind.PARENT_UPGRADE);
        assertThat(result.groups()).filteredOn(g -> g.lead().equals("org.springframework.cloud:spring-cloud-dependencies"))
                .singleElement().satisfies(g -> {
                    assertThat(g.toVersion()).isEqualTo("2025.0.3");
                    assertThat(g.fixes().total()).isEqualTo(2);
                });
        assertThat(result.groups()).filteredOn(g -> g.kind() == Kind.SPRING_BOOT).singleElement()
                .satisfies(g -> assertThat(g.notes()).anyMatch(n -> n.contains("Spring Cloud") && n.contains("2025.0.3")));
    }

    @Test
    void aFixVersionIsSuggestedAsMavenCentralSpellsIt() {
        var repo = List.of(dep("io.netty:netty-common", "4.1.101", true, own(Severity.HIGH, "4.1.118")));
        var result = new UpgradeGrouper(PlatformBom.NONE, central(java.util.Map.of("io.netty:netty-common", List.of("4.1.101", "4.1.118.Final"), "io.netty:netty-bom", List.of("4.1.118.Final"))))
                .group(repo);

        assertThat(result.groups()).extracting(UpgradeGroup::toVersion).containsExactly("4.1.118.Final");
    }

    @Test
    void aFixVersionThatIsNotPublishedIsNeverSuggested() {
        // Snyk lists 1.85 for bcprov-jdk15on, but the artifact was renamed after 1.70: only 1.70 exists.
        var repo = List.of(dep("org.bouncycastle:bcprov-jdk15on", "1.68", true, own(Severity.HIGH, "1.70"), own(Severity.CRITICAL, "1.85")));
        var result = new UpgradeGrouper(PlatformBom.NONE, central(java.util.Map.of("org.bouncycastle:bcprov-jdk15on", List.of("1.68", "1.70"))))
                .group(repo);

        assertThat(result.groups()).extracting(UpgradeGroup::toVersion).containsExactly("1.70");
        assertThat(result.noFix()).extracting(UpgradeGrouper.Unfixed::advice).allMatch(a -> a.contains("bcprov-jdk18on"));
    }

    @Test
    void stayingOnBootNeverUpgradesSpringBootAsALibrary() {
        // A directly declared, vulnerable Boot starter must not come back as "Upgrade Spring Boot" in a later step.
        var repo = List.of(
                dep("org.springframework.boot:spring-boot-starter-web", "2.7.10", true, own(Severity.HIGH, "2.7.18")),
                dep("org.springframework.boot:spring-boot", "2.7.10", false, own(Severity.MEDIUM, "2.7.18")),
                dep("org.apache.tomcat.embed:tomcat-embed-core", "9.0.75", false, own(Severity.HIGH, "9.0.98")));
        var result = new UpgradeGrouper(boot27and35()).group(repo, new Constraints(17, Constraints.STAY, false));

        assertThat(result.groups()).noneMatch(g -> g.members().stream().anyMatch(m -> m.packageName().startsWith("org.springframework.boot:")));
        assertThat(result.groups()).noneMatch(g -> g.kind() == Kind.SPRING_BOOT);
        assertThat(result.noFix()).extracting(UpgradeGrouper.Unfixed::packageName)
                .containsExactlyInAnyOrder("org.springframework.boot:spring-boot-starter-web", "org.springframework.boot:spring-boot");
        assertThat(result.noFix()).allMatch(u -> u.advice().contains("step 2"));
    }

    @Test
    void aChosenBootTargetIsOneDirectMigrationFromToday() {
        var result = new UpgradeGrouper(boot27and35()).group(bootTwoRepo(), new Constraints(17, "3.5.14", false));

        assertThat(result.groups()).extracting(UpgradeGroup::kind, UpgradeGroup::step, UpgradeGroup::fromVersion, UpgradeGroup::toVersion)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(Kind.SPRING_BOOT, Step.NEXT_MAJOR, "2.7.10", "3.5.14"));
        assertThat(result.groups().getFirst().prerequisite()).isNull();
        assertThat(result.groups().getFirst().fixes().total()).isEqualTo(3); // everything 2.7.18 and 3.5.14 fix together
        assertThat(result.noFix()).isEmpty();
    }

    @Test
    void textSayingThereIsNoFixIsNotAVersion() {
        VulnerableIssue unfixed = own(Severity.CRITICAL, "none", "listed");

        assertThat(unfixed.fixable()).isFalse();
        assertThat(FixCoverage.fixedAt(unfixed, "4.0.9")).isFalse();
        var result = new UpgradeGrouper(PlatformBom.NONE)
                .group(List.of(dep("com.example:lib", "4.0.2", true, unfixed)));
        assertThat(result.groups()).isEmpty();
        assertThat(result.noFix()).extracting(UpgradeGrouper.Unfixed::packageName).containsExactly("com.example:lib");
    }

    private static PlatformBom bootShipping(Map<String, String> managed) {
        return new PlatformBom() {
            @Override
            public List<String> candidatesAfter(String current) {
                return List.of("2.7.18");
            }

            @Override
            public Map<String, String> managedVersions(String release) {
                return managed;
            }
        };
    }

    @Test
    void neverRecommendsAnOverrideThatIsNotPublished() {
        PlatformBom boot = bootShipping(Map.of("org.eclipse.jetty:jetty-server", "9.4.53.v20231009"));
        ArtifactVersions published = (coordinate, version) -> !version.startsWith("9.4.65");
        var result = new UpgradeGrouper(boot, published).group(List.of(
                dep("org.springframework.boot:spring-boot", "2.7.17", false, own(Severity.MEDIUM, "2.7.18")),
                dep("org.eclipse.jetty:jetty-server", "9.4.53.v20231009", false, own(Severity.HIGH, "9.4.58.v20250814", "9.4.65"))));

        assertThat(result.groups()).filteredOn(g -> g.kind() == Kind.BOOT_PROPERTY)
                .extracting(UpgradeGroup::toVersion).containsExactly("9.4.58.v20250814");
    }

    @Test
    void undertowPatchCarriesItsCompanionSetting() {
        PlatformBom boot = bootShipping(Map.of("io.undertow:undertow-core", "2.2.28.Final"));
        var result = new UpgradeGrouper(boot).group(List.of(
                dep("org.springframework.boot:spring-boot", "2.7.17", false, own(Severity.MEDIUM, "2.7.18")),
                dep("io.undertow:undertow-core", "2.2.24.Final", false, own(Severity.HIGH, "2.2.39.Final"))));

        UpgradeGroup undertow = result.groups().stream().filter(g -> g.kind() == Kind.BOOT_PROPERTY).findFirst().orElseThrow();
        assertThat(undertow.how()).contains("<undertow.version>2.2.39.Final</undertow.version>")
                .contains("server.undertow.max-http-post-size=");
        assertThat(undertow.notes().getFirst()).contains("over 2 MB");
    }
}
