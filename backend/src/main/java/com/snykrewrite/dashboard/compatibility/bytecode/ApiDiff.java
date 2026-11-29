package com.snykrewrite.dashboard.compatibility.bytecode;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.Member;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Binary-incompatible removals between two versions of one artifact.
 *
 * @param removedClasses classes visible before and gone (or no longer visible) now
 * @param removedMembers members whose exact name+descriptor no longer links
 * @param addedClasses   count only; additions never break callers
 */
public record ApiDiff(List<String> removedClasses, List<RemovedMember> removedMembers, int addedClasses,
                      int classesBefore, int classesAfter) {

    public ApiDiff {
        removedClasses = List.copyOf(removedClasses);
        removedMembers = List.copyOf(removedMembers);
    }

    /**
     * @param signatureChanged a member of the same name still exists with another descriptor (source may still
     *                         compile; already-compiled callers get NoSuchMethodError)
     * @param maybeInherited   the new class's supertypes leave the artifact, so the member may still be inherited
     */
    public record RemovedMember(String owner, Member member, boolean signatureChanged, boolean maybeInherited) {
        public String symbol() {
            return owner + "#" + member.name() + member.descriptor();
        }
    }

    public boolean isEmpty() {
        return removedClasses.isEmpty() && removedMembers.isEmpty();
    }

    /** Classes whose removal or member removal matters; drives the jdeps filter regex. */
    public Set<String> affectedClasses() {
        return java.util.stream.Stream.concat(removedClasses.stream(), removedMembers.stream().map(RemovedMember::owner))
                .collect(Collectors.toSet());
    }
}
