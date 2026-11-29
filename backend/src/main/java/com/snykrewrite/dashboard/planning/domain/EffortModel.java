package com.snykrewrite.dashboard.planning.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Transparent effort estimate in points (roughly: 1 point = a small, low-risk change a developer can make, build
 * and verify quickly). Every addition is recorded as a reason so the estimate can be challenged.
 */
public final class EffortModel {

    public static final int MAX_COST = 20;

    private EffortModel() {
    }

    public record Estimate(int cost, List<String> reasons) {
    }

    /** Inputs known about an upgrade from the report and its compatibility analysis. */
    public record UpgradeFacts(String verdict, String analysisStatus, int blockers, int majors, boolean majorJump,
                               boolean jdkTooHigh, boolean transitive, int modules) {
    }

    public static Estimate upgrade(UpgradeFacts f) {
        List<String> reasons = new ArrayList<>();
        int cost;
        if (f.verdict() == null) {
            cost = 2;
            reasons.add("not analysed yet (+2, uncertainty)");
        } else {
            switch (f.verdict()) {
                case "COMPATIBLE" -> {
                    cost = 1;
                    reasons.add("verified compatible (1)");
                }
                case "REVIEW" -> {
                    cost = 3;
                    reasons.add("needs review (3)");
                }
                default -> {
                    cost = 5;
                    reasons.add("breaking (5)");
                }
            }
        }
        if (f.blockers() > 0) {
            int extra = Math.min(8, f.blockers());
            cost += extra;
            reasons.add(f.blockers() + " blocking problem(s) (+" + extra + ")");
        }
        if (f.majors() > 2) {
            cost += 1;
            reasons.add(f.majors() + " warnings (+1)");
        }
        if (f.majorJump()) {
            cost += 2;
            reasons.add("major version jump (+2)");
        }
        if (f.jdkTooHigh()) {
            cost += 5;
            reasons.add("needs a newer Java than the project (+5)");
        }
        if (f.transitive()) {
            reasons.add("transitive: pin via dependencyManagement / constraints");
        }
        if (f.modules() > 3) {
            cost += 1;
            reasons.add(f.modules() + " modules affected (+1)");
        }
        return new Estimate(Math.min(MAX_COST, cost), reasons);
    }

    /**
     * A grouped upgrade: the single-change estimate plus what the kind of change implies. A release train or BOM
     * bump is one edit however many jars move, but a wide blast radius means a wider regression run.
     */
    public static Estimate solution(UpgradeFacts f, String type, int jars) {
        Estimate base = upgrade(f);
        int cost = base.cost();
        List<String> reasons = new ArrayList<>(base.reasons());
        if ("SPRING_BOOT".equals(type)) {
            cost += 1;
            reasons.add("platform upgrade moves every Boot-managed library: full regression run (+1)");
        }
        if (jars > 5) {
            cost += 1;
            reasons.add(jars + " jars change in one edit (+1)");
        }
        return new Estimate(Math.min(MAX_COST, cost), reasons);
    }

    public static final int MAX_MIGRATION_COST = 40;

    /**
     * Moving a repository to a newer Java together with the upgrades that need it, as one piece of work:
     * toolchain and CI first, then the dependent upgrades, then (when crossed) the javax → jakarta rename.
     */
    public static Estimate javaMigration(Integer fromJava, int toJava, boolean jakarta, int upgradesCost) {
        List<String> reasons = new ArrayList<>();
        int base;
        if (fromJava == null) {
            base = 6;
            reasons.add("Java level not detected, assumed below " + toJava + ": move build, CI and runtime to Java " + toJava + " (6)");
        } else {
            int gap = toJava - fromJava;
            base = gap >= 9 ? 6 : gap >= 6 ? 4 : 3;
            reasons.add("Java " + fromJava + " → " + toJava + ": build, CI and runtime images (" + base + ")");
        }
        int cost = base;
        if (jakarta) {
            cost += 5;
            reasons.add("javax.* → jakarta.* rename across the code base, largely automatable with OpenRewrite (+5)");
        }
        cost += upgradesCost;
        reasons.add("upgrades that depend on the new Java (+" + upgradesCost + ")");
        return new Estimate(Math.min(MAX_MIGRATION_COST, cost), reasons);
    }

    /** Source-code findings of one rule: roughly a point per two findings, more for high severity. */
    public static Estimate codeFix(int findings, int highOrWorse) {
        int cost = Math.max(1, (int) Math.ceil(findings / 2.0) + (highOrWorse > 0 ? 1 : 0));
        List<String> reasons = new ArrayList<>(List.of(findings + " finding(s) to change by hand"));
        if (highOrWorse > 0) {
            reasons.add(highOrWorse + " high/critical need careful review (+1)");
        }
        return new Estimate(Math.min(MAX_COST, cost), reasons);
    }
}
