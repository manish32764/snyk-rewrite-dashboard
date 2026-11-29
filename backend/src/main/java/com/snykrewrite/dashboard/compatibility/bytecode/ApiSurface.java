package com.snykrewrite.dashboard.compatibility.bytecode;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Public + protected API of one artifact as seen by {@code javap}: classes, their supertypes, and members keyed by
 * {@code name + JVM descriptor} (the exact key the JVM links against, so it detects binary incompatibility).
 */
public record ApiSurface(Map<String, ClassApi> classes) {

    public ApiSurface {
        classes = Map.copyOf(classes);
    }

    public enum MemberKind { CONSTRUCTOR, METHOD, FIELD }

    public record Member(String name, String descriptor, MemberKind kind, String declaration) {
        public String key() {
            return name + descriptor;
        }
    }

    public record ClassApi(String name, String superName, List<String> interfaces, boolean isInterface,
                           Map<String, Member> members) {
        public ClassApi {
            interfaces = List.copyOf(interfaces);
            members = Map.copyOf(members);
        }

        public String packageName() {
            int dot = name.lastIndexOf('.');
            return dot < 0 ? "" : name.substring(0, dot);
        }

        public String simpleName() {
            String afterPackage = name.substring(name.lastIndexOf('.') + 1);
            return afterPackage.substring(afterPackage.lastIndexOf('$') + 1);
        }
    }

    public Optional<ClassApi> find(String className) {
        return Optional.ofNullable(classes.get(className));
    }

    /**
     * Resolution through the supertype graph contained in this artifact.
     *
     * @return {@code TRUE} found, {@code FALSE} provably absent, empty when the chain leaves the artifact
     *         (the member may be inherited from a JDK or third-party supertype)
     */
    public Optional<Boolean> resolves(String className, String memberKey) {
        Deque<String> queue = new ArrayDeque<>(List.of(className));
        Set<String> seen = new HashSet<>();
        boolean leftArtifact = false;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            ClassApi api = classes.get(current);
            if (api == null) {
                if (!"java.lang.Object".equals(current)) {
                    leftArtifact = true;
                }
                continue;
            }
            if (api.members().containsKey(memberKey)) {
                return Optional.of(Boolean.TRUE);
            }
            if (api.superName() != null) {
                queue.add(api.superName());
            }
            queue.addAll(api.interfaces());
        }
        return leftArtifact ? Optional.empty() : Optional.of(Boolean.FALSE);
    }
}
