package com.snykrewrite.dashboard.inventory;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses the text output of {@code mvn dependency:tree} (one tree per module, appended to one file):
 * <pre>
 * com.example:app:jar:1.0
 * +- org.springframework.kafka:spring-kafka:jar:3.3.4:compile
 * |  \- org.apache.kafka:kafka-clients:jar:3.8.1:compile
 * \- io.netty:netty-handler:jar:4.1.118.Final:compile
 * </pre>
 * Each jar is returned with the jar that brings it in (parent) and the dependency the module declares (root).
 */
final class DependencyTree {

    record Node(String module, String coordinate, String version, String scope, int depth, String parent,
                String parentVersion, String root, String rootVersion) {
    }

    private DependencyTree() {
    }

    static List<Node> parse(List<String> lines) {
        List<Node> out = new ArrayList<>();
        String module = null;
        String[] coordAt = new String[64];
        String[] versionAt = new String[64];
        for (String raw : lines) {
            String line = raw.stripTrailing();
            if (line.startsWith("[INFO] ")) {
                line = line.substring(7);
            }
            if (line.isBlank()) {
                continue;
            }
            int mark = Math.max(line.indexOf("+- "), line.indexOf("\\- "));
            if (mark < 0) {
                String[] p = line.trim().split(":");
                if (p.length >= 4 && !line.contains(" ")) {
                    module = p[0] + ":" + p[1];
                    coordAt[0] = module;
                    versionAt[0] = p[p.length - 1];
                }
                continue;
            }
            if (module == null || !line.substring(0, mark).matches("[| ]*")) {
                continue;
            }
            int depth = mark / 3 + 1;
            if (depth >= coordAt.length) {
                continue;
            }
            String spec = line.substring(mark + 3).trim();
            int space = spec.indexOf(' ');
            if (space > 0) {
                spec = spec.substring(0, space); // "(optional)" and similar remarks
            }
            String[] p = spec.split(":");
            // group:artifact:type:version:scope or group:artifact:type:classifier:version:scope
            if (p.length < 5) {
                continue;
            }
            String coordinate = p[0] + ":" + p[1];
            String version = p[p.length - 2];
            String scope = p[p.length - 1];
            coordAt[depth] = coordinate;
            versionAt[depth] = version;
            String parent = depth > 1 ? coordAt[depth - 1] : null;
            String parentVersion = depth > 1 ? versionAt[depth - 1] : null;
            String root = depth > 1 ? coordAt[1] : null;
            String rootVersion = depth > 1 ? versionAt[1] : null;
            out.add(new Node(module, coordinate, version, scope, depth, parent, parentVersion, root, rootVersion));
        }
        return out;
    }
}
