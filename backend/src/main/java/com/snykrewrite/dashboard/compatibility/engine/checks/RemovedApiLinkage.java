package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff.RemovedMember;
import com.snykrewrite.dashboard.compatibility.bytecode.ConstantPoolScanner;
import com.snykrewrite.dashboard.compatibility.bytecode.ConstantPoolScanner.MemberRef;
import com.snykrewrite.dashboard.compatibility.bytecode.JdepsAnalyzer;
import com.snykrewrite.dashboard.compatibility.bytecode.JdepsAnalyzer.ClassEdge;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Shared bytecode procedure used for first-party classes and for third-party jars alike:
 * jdeps narrows to classes that reference affected owners, then javap -v reads their constant pools for exact
 * member references. Returns hits keyed by the removed API symbol.
 */
@Component
class RemovedApiLinkage {

    private final JdepsAnalyzer jdeps;
    private final ConstantPoolScanner constantPool;

    RemovedApiLinkage(JdepsAnalyzer jdeps, ConstantPoolScanner constantPool) {
        this.jdeps = jdeps;
        this.constantPool = constantPool;
    }

    /** @param referrers classes in the container that reference the symbol */
    record Hit(String apiSymbol, boolean classRemoved, RemovedMember member, Set<String> referrers) {
    }

    List<Hit> find(Path container, ApiDiff diff, String multiRelease) {
        if (diff.isEmpty()) {
            return List.of();
        }
        List<ClassEdge> edges = jdeps.referencesTo(container, JdepsAnalyzer.regexFor(diff.affectedClasses()), multiRelease);
        if (edges.isEmpty()) {
            return List.of();
        }
        Map<String, Hit> hits = new LinkedHashMap<>();
        Set<String> removedClasses = Set.copyOf(diff.removedClasses());
        Set<String> referrersOfMemberOwners = new TreeSet<>();
        for (ClassEdge e : edges) {
            String target = outermostKnown(e.toClass(), removedClasses);
            if (target != null) {
                hits.computeIfAbsent(target, k -> new Hit(k, true, null, new TreeSet<>())).referrers().add(e.fromClass());
            } else {
                referrersOfMemberOwners.add(e.fromClass());
            }
        }
        if (!diff.removedMembers().isEmpty() && !referrersOfMemberOwners.isEmpty()) {
            Map<String, RemovedMember> byOwnerAndKey = new HashMap<>();
            diff.removedMembers().forEach(m -> byOwnerAndKey.put(m.owner() + "#" + m.member().key(), m));
            for (MemberRef ref : constantPool.references(container, referrersOfMemberOwners)) {
                RemovedMember removed = byOwnerAndKey.get(ref.owner() + "#" + ref.key());
                if (removed != null) {
                    hits.computeIfAbsent(removed.symbol(), k -> new Hit(k, false, removed, new TreeSet<>()))
                            .referrers().add(ref.fromClass());
                }
            }
        }
        return new ArrayList<>(hits.values());
    }

    private static String outermostKnown(String className, Set<String> removed) {
        if (removed.contains(className)) {
            return className;
        }
        int dollar = className.indexOf('$');
        return dollar > 0 && removed.contains(className.substring(0, dollar)) ? className.substring(0, dollar) : null;
    }

    static List<String> sample(Set<String> values) {
        return values.stream().limit(SourceUsageCheck.MAX_LOCATIONS).collect(Collectors.toList());
    }
}
