package com.snykrewrite.dashboard.inventory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyTreeTest {

    @Test
    void everyJarKnowsWhatBringsItIn() {
        var nodes = DependencyTree.parse(List.of(
                "com.example:app:jar:1.0",
                "+- org.springframework.kafka:spring-kafka:jar:3.3.4:compile",
                "|  +- org.apache.kafka:kafka-clients:jar:3.8.1:compile",
                "|  |  \\- com.github.luben:zstd-jni:jar:1.5.6-4:runtime",
                "|  \\- io.micrometer:micrometer-observation:jar:1.14.5:compile (optional)",
                "\\- io.netty:netty-handler:jar:linux-x86_64:4.1.118.Final:compile",
                "com.example:other:jar:1.0",
                "\\- org.yaml:snakeyaml:jar:2.3:compile"));

        assertThat(nodes).extracting(DependencyTree.Node::coordinate, DependencyTree.Node::version, DependencyTree.Node::depth,
                        DependencyTree.Node::parent, DependencyTree.Node::root)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("org.springframework.kafka:spring-kafka", "3.3.4", 1, null, null),
                        org.assertj.core.groups.Tuple.tuple("org.apache.kafka:kafka-clients", "3.8.1", 2, "org.springframework.kafka:spring-kafka", "org.springframework.kafka:spring-kafka"),
                        org.assertj.core.groups.Tuple.tuple("com.github.luben:zstd-jni", "1.5.6-4", 3, "org.apache.kafka:kafka-clients", "org.springframework.kafka:spring-kafka"),
                        org.assertj.core.groups.Tuple.tuple("io.micrometer:micrometer-observation", "1.14.5", 2, "org.springframework.kafka:spring-kafka", "org.springframework.kafka:spring-kafka"),
                        org.assertj.core.groups.Tuple.tuple("io.netty:netty-handler", "4.1.118.Final", 1, null, null),
                        org.assertj.core.groups.Tuple.tuple("org.yaml:snakeyaml", "2.3", 1, null, null));
        assertThat(nodes.get(1).parentVersion()).isEqualTo("3.3.4");
        assertThat(nodes.getLast().module()).isEqualTo("com.example:other");
    }
}
