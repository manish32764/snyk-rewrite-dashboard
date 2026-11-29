package com.snykrewrite.dashboard.usage;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyAnalysisServiceTest {

    @Test
    void readsMavensFindingsPerModule() {
        var parsed = DependencyAnalysisService.parse(List.of(
                "[INFO] --- dependency:3.8.1:analyze (default-cli) @ damai-common ---",
                "[WARNING] Used undeclared dependencies found:",
                "[WARNING]    org.springframework:spring-core:jar:6.1.8:compile",
                "[WARNING] Unused declared dependencies found:",
                "[WARNING]    org.springframework.boot:spring-boot-starter-web:jar:3.3.0:compile",
                "[WARNING]    io.netty:netty-resolver-dns-native-macos:jar:osx-aarch_64:4.1.110.Final:compile",
                "[INFO] --- dependency:3.8.1:analyze (default-cli) @ damai-redis ---",
                "[WARNING] Unused declared dependencies found:",
                "[WARNING]    com.example:damai-common:jar:0.0.1-SNAPSHOT:compile"));

        assertThat(parsed.modules()).containsExactly("damai-common", "damai-redis");
        assertThat(parsed.entries()).extracting(DependencyAnalysisService.Entry::module, DependencyAnalysisService.Entry::finding,
                        DependencyAnalysisService.Entry::coordinate, DependencyAnalysisService.Entry::version)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("damai-common", "USED_UNDECLARED", "org.springframework:spring-core", "6.1.8"),
                        org.assertj.core.groups.Tuple.tuple("damai-common", "UNUSED_DECLARED", "org.springframework.boot:spring-boot-starter-web", "3.3.0"),
                        org.assertj.core.groups.Tuple.tuple("damai-common", "UNUSED_DECLARED", "io.netty:netty-resolver-dns-native-macos", "4.1.110.Final"),
                        org.assertj.core.groups.Tuple.tuple("damai-redis", "UNUSED_DECLARED", "com.example:damai-common", "0.0.1-SNAPSHOT"));
    }

    @Test
    void sortsWhatMavenCannotSee() {
        Set<String> own = Set.of("damai-common");
        var v = (java.util.function.Function<String, String>) c -> DependencyAnalysisService.classify(
                new DependencyAnalysisService.Entry("m", "UNUSED_DECLARED", c, "1", "compile"), own, null, Map.of())[1];
        assertThat(v.apply("org.springframework.boot:spring-boot-starter-web")).isEqualTo("CHECK");
        assertThat(v.apply("org.projectlombok:lombok")).isEqualTo("KEEP_CHANGE_SCOPE");
        assertThat(v.apply("com.mysql:mysql-connector-j")).isEqualTo("KEEP");
        assertThat(v.apply("org.apache.logging.log4j:log4j-slf4j-impl")).isEqualTo("KEEP");
        assertThat(v.apply("com.example:damai-common")).isEqualTo("CHECK");
        assertThat(v.apply("commons-lang:commons-lang")).isEqualTo("REMOVE");
        assertThat(v.apply("org.webjars.npm:bootstrap")).isEqualTo("KEEP");
        assertThat(v.apply("com.github.ben-manes.caffeine:caffeine")).isEqualTo("KEEP");
    }

    @Test
    void removesOnlyFromDependenciesNeverFromDependencyManagement() {
        String pom = """
                <project>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>commons-lang</groupId><artifactId>commons-lang</artifactId><version>2.6</version></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency>
                      <groupId>commons-lang</groupId>
                      <artifactId>commons-lang</artifactId>
                    </dependency>
                    <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId></dependency>
                  </dependencies>
                </project>
                """;
        String out = RemovalProofService.removeFrom(pom, "commons-lang", "commons-lang");
        assertThat(out).contains("<version>2.6</version>"); // the managed version stays
        assertThat(out.split("<artifactId>commons-lang</artifactId>", -1)).hasSize(2); // one occurrence left: the managed one
        assertThat(out).contains("slf4j-api");
    }
}
