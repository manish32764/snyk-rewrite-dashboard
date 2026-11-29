package com.snykrewrite.dashboard.compatibility.bytecode;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff.RemovedMember;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.ClassApi;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.Member;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Pure function: compares two {@link ApiSurface}s the way the JVM linker would. */
@Component
public class ApiDiffer {

    public ApiDiff diff(ApiSurface before, ApiSurface after) {
        List<String> removedClasses = new ArrayList<>();
        List<RemovedMember> removedMembers = new ArrayList<>();
        for (ClassApi old : before.classes().values()) {
            Optional<ClassApi> now = after.find(old.name());
            if (now.isEmpty()) {
                removedClasses.add(old.name());
                continue;
            }
            for (Member member : old.members().values()) {
                // Constructors are never inherited: only the class's own declaration counts.
                Optional<Boolean> resolves = member.kind() == ApiSurface.MemberKind.CONSTRUCTOR
                        ? Optional.of(now.get().members().containsKey(member.key()))
                        : after.resolves(old.name(), member.key());
                if (resolves.orElse(false)) {
                    continue;
                }
                boolean sameNameExists = now.get().members().values().stream()
                        .anyMatch(m -> m.name().equals(member.name()) && m.kind() == member.kind());
                removedMembers.add(new RemovedMember(old.name(), member, sameNameExists, resolves.isEmpty()));
            }
        }
        removedClasses.sort(String::compareTo);
        removedMembers.sort((a, b) -> a.symbol().compareTo(b.symbol()));
        int added = (int) after.classes().keySet().stream().filter(c -> !before.classes().containsKey(c)).count();
        return new ApiDiff(removedClasses, removedMembers, added, before.classes().size(), after.classes().size());
    }
}
