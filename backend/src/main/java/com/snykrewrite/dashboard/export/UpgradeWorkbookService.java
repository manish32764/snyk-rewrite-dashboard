package com.snykrewrite.dashboard.export;

import com.snykrewrite.dashboard.code.CodeIssueService;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.usage.DependencyAnalysisService;
import com.snykrewrite.dashboard.upgrade.application.ChangeRiskService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.JarCheck;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Scenario;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Scenarios;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Solution;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One repository's upgrade as an Excel workbook: the decisions, every build change in order, every jar it moves,
 * the code that must change (and the code to review), other jars it affects, Snyk Code issues with their fix, what
 * stays open, and the settings to check. Built from the same plan the planner shows (the repository's saved Java and
 * Spring Boot decisions unless others are given).
 */
@Service
public class UpgradeWorkbookService {

    private static final int MAX_ROWS = 5000;
    private static final List<String> SOURCE_KINDS = List.of("REMOVED_CLASS_USED_BY_SOURCE", "REMOVED_MEMBER_USED_BY_SOURCE");
    private static final List<String> DEPENDENCY_KINDS = List.of("REMOVED_CLASS_USED_BY_DEPENDENCY", "REMOVED_MEMBER_USED_BY_DEPENDENCY",
            "MISSING_TRANSITIVE_CLASS", "DEPENDENCY_VERSION_CONFLICT");

    private final UpgradeGroupService plans;
    private final ChangeRiskService risks;
    private final CodeIssueService codeIssues;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DependencyAnalysisService usage;

    UpgradeWorkbookService(UpgradeGroupService plans, ChangeRiskService risks, CodeIssueService codeIssues, JdbcClient jdbc, JsonMapper json,
                           DependencyAnalysisService usage) {
        this.usage = usage;
        this.plans = plans;
        this.risks = risks;
        this.codeIssues = codeIssues;
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Export(String fileName, byte[] bytes) {
    }

    /** @param java / boot the decisions; null = the repository's saved decision, else the planner's default */
    public Export export(long projectId, Integer java, String boot, Set<String> skip) throws IOException {
        Scenarios sc = plans.scenarios(projectId);
        Scenario scenario = scenario(sc, java, boot);
        RepoFixPlan plan = plans.plan(projectId, scenario);
        List<Solution> steps = plan.solutions().stream()
                .filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT || !skip.contains(s.group().id()))
                .filter(s -> s.requiredJava() == null || scenario.java() == null || s.requiredJava() <= scenario.java())
                .sorted(Comparator.comparingInt(UpgradeWorkbookService::order))
                .toList();

        // Code usage of every jar the plan moves (exact: read from the jars' own packages).
        Map<String, ChangeRiskService.JarRisk> risk = new HashMap<>();
        List<ChangeRiskService.JarRef> refs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        steps.forEach(s -> s.group().members().forEach(m -> {
            if (seen.add(m.packageName() + "@" + m.fromVersion())) {
                refs.add(new ChangeRiskService.JarRef(m.packageName(), m.fromVersion()));
            }
        }));
        for (int i = 0; i < refs.size(); i += 80) {
            risks.assess(projectId, refs.subList(i, Math.min(refs.size(), i + 80))).forEach(r -> risk.put(r.packageName(), r));
        }
        Map<String, JarCheck> checks = new HashMap<>();
        steps.forEach(s -> s.verification().checks().forEach(c -> checks.put(c.packageName() + "|" + c.toVersion(), c)));

        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Styles st = new Styles(wb);
            summary(wb, st, sc, scenario, plan, steps);
            upgradeSteps(wb, st, sc, scenario, steps, risk, checks);
            jarChanges(wb, st, steps, risk, checks);
            codeChanges(wb, st, steps, checks, scenario, plan);
            codeToReview(wb, st, steps, risk);
            otherJars(wb, st, steps, checks);
            snykCode(wb, st, projectId);
            stillOpen(wb, st, plan);
            settings(wb, st, steps, risk);
            unused(wb, st, projectId);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            String file = plan.slug().replace('/', '_') + "-upgrade-" + DateTimeFormatter.ofPattern("yyyy-MM-dd").format(ZonedDateTime.now()) + ".xlsx";
            return new Export(file, out.toByteArray());
        }
    }

    private static Scenario scenario(Scenarios sc, Integer java, String boot) {
        if (sc.java().isEmpty()) {
            return new Scenario(java, boot);
        }
        int release = java != null ? java : sc.javaTarget() != null ? sc.javaTarget() : sc.javaNow();
        UpgradeGroupService.JavaChoice choice = sc.java().stream().filter(j -> j.release() == release).findFirst()
                .orElseGet(() -> sc.java().stream().filter(UpgradeGroupService.JavaChoice::current).findFirst().orElse(sc.java().getFirst()));
        String b = boot != null ? boot : choice.boot().stream().filter(x -> x.target().equals(sc.bootTarget()) && x.allowed())
                .map(UpgradeGroupService.BootChoice::target).findFirst().orElse(choice.bestBoot());
        return new Scenario(choice.release(), b);
    }

    private static int order(Solution s) {
        UpgradeGroup g = s.group();
        if (g.kind() == UpgradeGroup.Kind.SPRING_BOOT) {
            return 0;
        }
        if (g.lead().endsWith(":spring-cloud-dependencies")) {
            return 1;
        }
        return switch (g.kind()) {
            case BOOT_PROPERTY -> 2;
            case RELEASE_TRAIN, DIRECT, PARENT_UPGRADE -> 3;
            default -> 4;
        };
    }

    private static String kind(UpgradeGroup g) {
        if (g.lead().endsWith(":spring-cloud-dependencies")) {
            return "Spring Cloud release (moves with Spring Boot)";
        }
        return switch (g.kind()) {
            case SPRING_BOOT -> "Spring Boot upgrade";
            case BOOT_PROPERTY -> "Patch a library Spring Boot ships (one property)";
            case RELEASE_TRAIN -> "Upgrade a library family (one version)";
            case DIRECT -> "Upgrade a library you declare";
            case PARENT_UPGRADE -> "Upgrade the library that brings vulnerable jars in";
            case VERSION_PIN -> "Force a version - last resort (<dependencyManagement>)";
        };
    }

    private static String name(UpgradeGroup g) {
        if (g.kind() == UpgradeGroup.Kind.SPRING_BOOT) {
            return "Spring Boot";
        }
        if (g.lead().endsWith(":spring-cloud-dependencies")) {
            return "Spring Cloud";
        }
        return artifact(g.lead()).replaceAll("-(bom|dependencies)$", "");
    }

    private static String artifact(String coordinate) {
        return coordinate == null ? "" : coordinate.substring(coordinate.indexOf(':') + 1);
    }

    private static String verdict(JarCheck c) {
        if (c == null || c.verdict() == null) {
            return c != null && c.status() != null && !"COMPLETED".equals(c.status()) ? "checking" : "not checked";
        }
        return switch (c.verdict()) {
            case "COMPATIBLE" -> "API compatible";
            case "REVIEW" -> "API changes - review";
            case "BREAKING" -> "API removed - will break" + (c.blockers() > 0 ? " (" + c.blockers() + " blockers)" : "");
            default -> c.verdict();
        };
    }

    private static String codeUse(ChangeRiskService.JarRisk r) {
        if (r == null) {
            return "";
        }
        return switch (r.usage()) {
            case "USED" -> "Used in " + r.files() + " file" + (r.files() == 1 ? "" : "s");
            case "NOT_USED" -> "Not used by your code";
            default -> "Unknown (sources not found)";
        };
    }

    // ------------------------------------------------------------------------------------------------- sheets

    private void summary(XSSFWorkbook wb, Styles st, Scenarios sc, Scenario scenario, RepoFixPlan plan, List<Solution> steps) {
        Sheet sh = wb.createSheet("Summary");
        sh.setColumnWidth(0, 40 * 256);
        sh.setColumnWidth(1, 90 * 256);
        int r = 0;
        Row title = sh.createRow(r++);
        cell(title, 0, "Upgrade plan - " + plan.slug(), st.title);
        title.setHeightInPoints(26);
        cell(sh.createRow(r++), 0, "Generated " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(ZonedDateTime.now())
                + " by the Snyk Rewrite Dashboard from the latest Snyk scan.", st.muted);
        r++;
        SeverityCounts open = plan.openNow();
        SeverityCounts fixed = steps.stream().map(s -> s.group().fixes()).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
        Object[][] facts = {
                {"Decisions", null},
                {"Java", javaText(sc, scenario)},
                {"Spring Boot", sc.bootNow() == null ? "not a Spring Boot repository"
                        : steps.stream().filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT).findFirst()
                        .map(s -> sc.bootNow() + " → " + s.group().toVersion() + (s.group().jakarta() ? "  (javax → jakarta migration)" : ""))
                        .orElse("stay on " + sc.bootNow() + " (patches only)")},
                {"Spring Cloud", steps.stream().filter(s -> s.group().lead().endsWith(":spring-cloud-dependencies")).findFirst()
                        .map(s -> "→ " + s.group().toVersion() + " (the release built for this Spring Boot)").orElse("—")},
                {"Vulnerabilities (open Snyk dependency findings)", null},
                {"Open today", sev(open)},
                {"Fixed by this plan", sev(fixed)},
                {"Left open after the plan", sev(minus(open, fixed))},
                {"Changes", null},
                {"Build changes, in order", steps.size() + " (sheet \"1 Upgrade steps\")"},
                {"Jars that change version", steps.stream().mapToLong(s -> s.group().members().size()).sum() + " (sheet \"2 Jar changes\")"},
                {"Jars still vulnerable after the plan", plan.noFix().size() + " (sheet \"7 Still open\")"},
                {"How to read this workbook", null},
                {"1 Upgrade steps", "Every build change, in the order to apply them: what to change in pom.xml / build.gradle, what it fixes, how risky it is."},
                {"2 Jar changes", "Every jar whose version changes, its version today and after, and how it gets there."},
                {"3 Code changes required", "Places in YOUR code that must change: APIs the new versions removed, Java level, javax → jakarta."},
                {"4 Code to review", "Places in your code that import a jar whose version changes - not broken, but worth a look after the upgrade."},
                {"5 Other jars affected", "Other jars on your classpath that use an API a new version removed - they may fail at run time."},
                {"6 Snyk Code issues", "Security issues in your own code (SAST) and how Snyk says to fix them."},
                {"7 Still open", "Vulnerable jars no change within these decisions fixes, and what to do instead."},
                {"8 Settings to check", "Your application settings that configure a jar whose version changes."},
        };
        for (Object[] f : facts) {
            Row row = sh.createRow(r++);
            if (f[1] == null) {
                r++;
                cell(row, 0, (String) f[0], st.section);
                sh.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 0, 1));
            } else {
                cell(row, 0, (String) f[0], st.label);
                cell(row, 1, (String) f[1], st.wrap);
            }
        }
    }

    private static String javaText(Scenarios sc, Scenario scenario) {
        if (scenario.java() == null || scenario.java() == sc.javaNow()) {
            return "stay on Java " + sc.javaNow();
        }
        return "Java " + sc.javaNow() + " → " + scenario.java() + "  (set maven.compiler.release / java.version to " + scenario.java()
                + "; build and run with JDK " + scenario.java() + ")";
    }

    private void upgradeSteps(XSSFWorkbook wb, Styles st, Scenarios sc, Scenario scenario, List<Solution> steps,
                              Map<String, ChangeRiskService.JarRisk> risk, Map<String, JarCheck> checks) {
        Sheet sh = sheet(wb, st, "1 Upgrade steps", new String[]{"#", "Step", "Library", "From", "To", "What to change in your build",
                "Fixes (total)", "Critical", "High", "Medium", "Low", "Vulnerable jars it fixes", "API check (worst jar)", "Your code",
                "Needs Java", "javax → jakarta", "Do first", "Notes"}, new int[]{5, 34, 26, 16, 16, 60, 10, 9, 9, 9, 9, 50, 26, 22, 10, 12, 30, 70});
        int r = 1;
        int n = 1;
        if (scenario.java() != null && scenario.java() > sc.javaNow()) {
            Row row = sh.createRow(r++);
            Object[] v = {n++, "Raise the Java release", "Java (JDK)", String.valueOf(sc.javaNow()), String.valueOf(scenario.java()),
                    "<maven.compiler.release>" + scenario.java() + "</maven.compiler.release> (or java.version); build and run with JDK " + scenario.java(),
                    null, null, null, null, null, "", "", "", "", "", "",
                    "Needed by: " + sc.java().stream().filter(j -> j.release() == scenario.java()).findFirst()
                            .map(j -> String.join("; ", j.unlocks())).orElse("")};
            fill(row, v, st);
        }
        Map<String, Integer> numberOf = new HashMap<>();
        for (Solution s : steps) {
            UpgradeGroup g = s.group();
            numberOf.put(g.id(), n);
            JarCheck worst = g.members().stream().map(m -> checks.get(m.packageName() + "|" + m.toVersion())).filter(c -> c != null)
                    .max(Comparator.comparingInt(c -> c.verdict() == null ? 0 : switch (c.verdict()) {
                        case "BREAKING" -> 3;
                        case "REVIEW" -> 2;
                        default -> 1;
                    })).orElse(null);
            int usedFiles = g.members().stream().map(m -> risk.get(m.packageName())).filter(x -> x != null && "USED".equals(x.usage()))
                    .mapToInt(ChangeRiskService.JarRisk::files).sum();
            boolean anyKnown = g.members().stream().anyMatch(m -> risk.get(m.packageName()) != null && !"NO_SOURCES".equals(risk.get(m.packageName()).usage()));
            String jars = String.join(", ", g.members().stream().map(m -> artifact(m.packageName()) + " " + m.fromVersion()).toList());
            String pre = g.prerequisite() == null ? "" : steps.stream().filter(x -> x.group().id().equals(g.prerequisite())).findFirst()
                    .map(x -> "#" + numberOf.getOrDefault(x.group().id(), 0) + " " + name(x.group())).orElse("");
            Row row = sh.createRow(r++);
            Object[] v = {n++, kind(g), name(g), g.fromVersion(), g.toVersion(), g.how(), g.fixes().total(), g.fixes().critical(),
                    g.fixes().high(), g.fixes().medium(), g.fixes().low(), jars, g.kind() == UpgradeGroup.Kind.SPRING_BOOT && worst == null ? "see sheet 2" : verdict(worst),
                    g.kind() == UpgradeGroup.Kind.SPRING_BOOT ? "" : usedFiles > 0 ? "Used in " + usedFiles + " file(s)" : anyKnown ? "Not used by your code" : "",
                    s.requiredJava() == null ? "" : String.valueOf(s.requiredJava()), g.jakarta() ? "yes" : "", pre, String.join("\n", g.notes())};
            fill(row, v, st);
            if (worst != null && "BREAKING".equals(worst.verdict())) {
                row.getCell(12).setCellStyle(st.bad);
            }
        }
        finish(sh, r, 18);
    }

    private void jarChanges(XSSFWorkbook wb, Styles st, List<Solution> steps, Map<String, ChangeRiskService.JarRisk> risk, Map<String, JarCheck> checks) {
        Sheet sh = sheet(wb, st, "2 Jar changes", new String[]{"Step", "Jar", "Group", "Version today", "Version after", "How it gets there",
                "Brought in by", "Fixes (total)", "Critical", "High", "Medium", "Low", "API check", "Your code"},
                new int[]{28, 34, 36, 18, 18, 40, 40, 10, 9, 9, 9, 9, 28, 24});
        int r = 1;
        for (Solution s : steps) {
            UpgradeGroup g = s.group();
            for (UpgradeGroup.Member m : g.members()) {
                Row row = sh.createRow(r++);
                String how = m.toVersion() == null ? "comes with the new " + name(g) + " (its version decides)"
                        : m.direct() ? "declared in your build - change its version" : switch (g.kind()) {
                            case SPRING_BOOT -> "managed by Spring Boot - follows the Spring Boot version";
                            case BOOT_PROPERTY -> "Spring Boot property override";
                            case VERSION_PIN -> "forced in <dependencyManagement>";
                            default -> "follows the shared version of its family";
                        };
                JarCheck c = checks.get(m.packageName() + "|" + m.toVersion());
                Object[] v = {name(g) + " → " + g.toVersion(), artifact(m.packageName()), m.packageName().split(":")[0], m.fromVersion(),
                        m.toVersion() == null ? "(decided by " + name(g) + ")" : m.toVersion(), how, m.via() == null ? (m.direct() ? "you (direct dependency)" : "") : m.via(),
                        m.fixes().total(), m.fixes().critical(), m.fixes().high(), m.fixes().medium(), m.fixes().low(), m.toVersion() == null ? "" : verdict(c),
                        codeUse(risk.get(m.packageName()))};
                fill(row, v, st);
                if (c != null && "BREAKING".equals(c.verdict())) {
                    row.getCell(12).setCellStyle(st.bad);
                }
                if (r > MAX_ROWS) {
                    break;
                }
            }
        }
        finish(sh, r, 14);
    }

    private record Finding(String packageName, String from, String to, String kind, String severity, String symbol, String detail, JsonNode evidence) {
    }

    private List<Finding> findings(Map<String, JarCheck> checks, List<String> kinds) {
        List<Long> ids = checks.values().stream().map(JarCheck::analysisId).filter(id -> id > 0).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT sp.namespace || ':' || sp.name, a.from_version, a.to_version, f.kind, f.severity, f.symbol, f.detail, f.evidence::text
                          FROM compatibility_finding f
                          JOIN compatibility_analysis a ON a.id = f.analysis_id
                          JOIN software_package sp ON sp.id = a.package_id
                         WHERE f.analysis_id = ANY(?) AND f.kind = ANY(?)
                         ORDER BY sp.name, f.severity, f.symbol
                        """)
                .params(ids.toArray(Long[]::new), kinds.toArray(String[]::new))
                .query((rs, n) -> new Finding(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), json.readTree(rs.getString(8)))).list();
    }

    private void codeChanges(XSSFWorkbook wb, Styles st, List<Solution> steps, Map<String, JarCheck> checks, Scenario scenario, RepoFixPlan plan) {
        Sheet sh = sheet(wb, st, "3 Code changes required", new String[]{"Why", "Jar", "Version change", "File", "Line", "Your code",
                "What the new version no longer has", "What to do", "Detail (from the API check)"}, new int[]{30, 30, 24, 70, 8, 50, 55, 70, 70});
        int r = 1;
        // Java level
        if (scenario.java() != null && plan.javaRelease() != null && scenario.java() > plan.javaRelease()) {
            r = row(sh, st, r, "Java release", "JDK", plan.javaRelease() + " → " + scenario.java(), "pom.xml / build.gradle", null, "",
                    "Code compiled for Java " + plan.javaRelease(),
                    "Set maven.compiler.release (or <java.version>) to " + scenario.java() + "; upgrade maven-compiler-plugin (3.11+), Lombok (1.18.30+), "
                            + "MapStruct (1.5+), JaCoCo (0.8.11+) if older; replace removed JDK APIs (javax.xml.bind → jakarta.xml.bind, sun.misc.*).");
        }
        // javax -> jakarta
        if (steps.stream().anyMatch(s -> s.group().jakarta())) {
            r = row(sh, st, r, "Java EE → Jakarta EE", "Spring Boot 3+ / Jakarta libraries", "javax.* → jakarta.*", "every file importing them", null, "",
                    "javax.servlet, javax.persistence, javax.validation, javax.annotation (PostConstruct, PreDestroy, Resource), javax.transaction, javax.websocket, javax.mail",
                    "Rename these imports to jakarta.* (keep JDK packages: javax.sql, javax.crypto, javax.net, javax.naming...). Replace javax-only libraries with their Jakarta versions.");
        }
        if (steps.stream().anyMatch(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT && s.group().step() == UpgradeGroup.Step.NEXT_MAJOR)) {
            UpgradeGroup boot = steps.stream().filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT).findFirst().get().group();
            r = row(sh, st, r, "Spring Boot major migration", "Spring Boot", boot.fromVersion() + " → " + boot.toVersion(), "configuration and security classes", null, "",
                    "Deprecated APIs and renamed properties of the previous major",
                    "Follow the Spring Boot " + boot.toVersion().split("\\.")[0] + ".x migration guide: WebSecurityConfigurerAdapter → SecurityFilterChain bean, "
                            + "authorizeRequests/antMatchers → authorizeHttpRequests/requestMatchers, renamed properties (spring.redis → spring.data.redis...), "
                            + "spring.factories → AutoConfiguration.imports, trailing-slash matching off, Hibernate 6.");
        }
        // Removed APIs your code uses (from the bytecode checks)
        for (Finding f : findings(checks, SOURCE_KINDS)) {
            JsonNode usages = f.evidence().path("usages");
            String action = action(f);
            if (!usages.isArray() || usages.isEmpty()) {
                r = row(sh, st, r, "API removed", artifact(f.packageName()), f.from() + " → " + f.to(), "", null, "", f.symbol(), action, f.detail());
                continue;
            }
            for (JsonNode u : usages) {
                r = row(sh, st, r, "API removed (" + f.severity().toLowerCase() + ")", artifact(f.packageName()), f.from() + " → " + f.to(),
                        u.path("file").asString(""), u.path("line").asInt(0), u.path("evidence").asString(""), f.symbol(), action, f.detail());
                if (r > MAX_ROWS) {
                    break;
                }
            }
        }
        if (r == 1) {
            row(sh, st, r++, "Nothing found", "", "", "", null, "",
                    "No API your code uses was removed by the checked versions.",
                    "Unchecked jars (sheet 1, \"not checked\") are not covered - run their API checks in the planner.");
        }
        finish(sh, r, 8);
    }

    /** What a developer does about one removed API their code uses. */
    private static String action(Finding f) {
        String symbol = f.symbol() == null ? "" : f.symbol();
        String owner = symbol.contains("#") ? symbol.substring(0, symbol.indexOf('#')) : symbol;
        String simple = owner.substring(owner.lastIndexOf('.') + 1);
        String member = symbol.contains("#") ? symbol.substring(symbol.indexOf('#') + 1) : null;
        String where = f.packageName().startsWith("org.springframework")
                ? "the Spring " + (f.packageName().startsWith("org.springframework.boot") ? "Boot " : "") + f.to().split("\\.")[0] + ".x migration guide"
                : "the release notes of " + artifact(f.packageName()) + " " + f.to();
        String what = member != null
                ? "Stop calling " + simple + "." + member.replaceAll("\\(.*", "") + "() - it is gone in " + f.to()
                : "Replace " + simple + " - it is no longer in " + artifact(f.packageName()) + " " + f.to();
        return what + ". Use the replacement named in " + where + ". The code does not compile until this changes "
                + "(Claude can write it: planner → Write the code changes).";
    }

    private void codeToReview(XSSFWorkbook wb, Styles st, List<Solution> steps, Map<String, ChangeRiskService.JarRisk> risk) {
        Sheet sh = sheet(wb, st, "4 Code to review", new String[]{"Jar", "Version change", "Files using it", "File", "Line", "Import / usage"},
                new int[]{30, 26, 12, 80, 8, 70});
        int r = 1;
        Set<String> done = new LinkedHashSet<>();
        for (Solution s : steps) {
            for (UpgradeGroup.Member m : s.group().members()) {
                ChangeRiskService.JarRisk jr = risk.get(m.packageName());
                if (jr == null || !"USED".equals(jr.usage()) || !done.add(m.packageName())) {
                    continue;
                }
                for (var u : jr.samples()) {
                    r = row(sh, st, r, artifact(m.packageName()), m.fromVersion() + " → " + (m.toVersion() == null ? "(with " + name(s.group()) + ")" : m.toVersion()),
                            jr.files(), u.file(), u.line(), u.evidence());
                }
            }
        }
        if (r == 1) {
            row(sh, st, r++, "Your code imports none of the jars that change", "", null, "", null, "");
        }
        finish(sh, r, 6);
    }

    private void otherJars(XSSFWorkbook wb, Styles st, List<Solution> steps, Map<String, JarCheck> checks) {
        Sheet sh = sheet(wb, st, "5 Other jars affected", new String[]{"Changed jar", "Version change", "Severity", "Problem",
                "Affected jar (uses it)", "What it uses", "Detail"}, new int[]{30, 24, 10, 30, 40, 60, 80});
        int r = 1;
        for (Finding f : findings(checks, DEPENDENCY_KINDS)) {
            if ("INFO".equals(f.severity()) || "MINOR".equals(f.severity())) {
                continue;
            }
            String problem = switch (f.kind()) {
                case "REMOVED_CLASS_USED_BY_DEPENDENCY" -> "removed class used by another jar";
                case "REMOVED_MEMBER_USED_BY_DEPENDENCY" -> "removed method/field used by another jar";
                case "MISSING_TRANSITIVE_CLASS" -> "needs a class nothing provides";
                default -> "needs another version of a dependency";
            };
            r = row(sh, st, r, artifact(f.packageName()), f.from() + " → " + f.to(), f.severity().toLowerCase(), problem,
                    f.evidence().path("consumer").asString(""), f.symbol(), f.detail());
            if (r > MAX_ROWS) {
                break;
            }
        }
        if (r == 1) {
            row(sh, st, r++, "No other jar uses an API the checked versions removed", "", "", "", "", "", "");
        }
        finish(sh, r, 7);
    }

    private void snykCode(XSSFWorkbook wb, Styles st, long projectId) {
        Sheet sh = sheet(wb, st, "6 Snyk Code issues", new String[]{"Severity", "Issue", "Rule", "CWE", "File", "Line", "In tests",
                "Why Snyk flags it", "How to fix"}, new int[]{10, 36, 30, 10, 80, 8, 9, 60, 80});
        int r = 1;
        CodeIssueService.Overview o = codeIssues.overview(projectId);
        for (CodeIssueService.RuleGroup g : o.rules()) {
            for (CodeIssueService.CodeIssue i : g.issues()) {
                Row row = sh.createRow(r++);
                fill(row, new Object[]{i.severity(), g.title(), g.ruleId(), g.cwe(), i.file(), i.line(), g.tests() ? "yes" : "", g.risk(), g.fix()}, st);
                row.getCell(0).setCellStyle(st.severity(i.severity()));
                if (r > MAX_ROWS) {
                    break;
                }
            }
        }
        if (r == 1) {
            row(sh, st, r++, "", "No open Snyk Code issues", "", "", "", null, "", "", "");
        }
        finish(sh, r, 9);
    }

    private void stillOpen(XSSFWorkbook wb, Styles st, RepoFixPlan plan) {
        Sheet sh = sheet(wb, st, "7 Still open", new String[]{"Jar", "Group", "Version", "Brought in by", "Open (total)", "Critical", "High",
                "Medium", "Low", "What to do"}, new int[]{30, 36, 16, 40, 10, 9, 9, 9, 9, 90});
        int r = 1;
        for (var u : plan.noFix()) {
            Row row = sh.createRow(r++);
            fill(row, new Object[]{artifact(u.packageName()), u.packageName().split(":")[0], u.installedVersion(), u.via() == null ? (u.direct() ? "you" : "") : u.via(),
                    u.open().total(), u.open().critical(), u.open().high(), u.open().medium(), u.open().low(), u.advice()}, st);
        }
        if (r == 1) {
            row(sh, st, r++, "Every vulnerable jar is fixed by the plan", "", "", "", null, null, null, null, null, "");
        }
        finish(sh, r, 10);
    }

    private void settings(XSSFWorkbook wb, Styles st, List<Solution> steps, Map<String, ChangeRiskService.JarRisk> risk) {
        Sheet sh = sheet(wb, st, "8 Settings to check", new String[]{"Jar", "Version change", "Setting", "File"}, new int[]{30, 26, 60, 70});
        int r = 1;
        Set<String> done = new LinkedHashSet<>();
        for (Solution s : steps) {
            for (UpgradeGroup.Member m : s.group().members()) {
                ChangeRiskService.JarRisk jr = risk.get(m.packageName());
                if (jr == null || !done.add(m.packageName())) {
                    continue;
                }
                for (var c : jr.settings()) {
                    r = row(sh, st, r, artifact(m.packageName()), m.fromVersion() + " → " + (m.toVersion() == null ? "(with " + name(s.group()) + ")" : m.toVersion()),
                            c.key(), c.file());
                }
            }
        }
        if (r == 1) {
            row(sh, st, r++, "None of your application settings configure a jar that changes", "", "", "");
        }
        finish(sh, r, 4);
    }

    /** Sheet 9: declared dependencies the repository never uses (Maven dependency:analyze), with what removing each removes. */
    private void unused(XSSFWorkbook wb, Styles st, long projectId) {
        Sheet sh = sheet(wb, st, "9 Unused dependencies",
                new String[]{"Verdict", "Dependency", "Version", "Module", "Why", "Jars removed with it", "Vulnerabilities removed", "Proof (build + tests without it)"},
                new int[]{22, 44, 16, 26, 60, 50, 30, 50});
        DependencyAnalysisService.Analysis a = usage.get(projectId);
        int r = 1;
        if (!"DONE".equals(a.status())) {
            row(sh, st, r, "Not analysed", "Run 'Find unused dependencies' in the planner (step: Remove what you do not use), then export again.");
            return;
        }
        for (DependencyAnalysisService.Finding f : a.findings()) {
            if (!"UNUSED_DECLARED".equals(f.finding())) {
                continue;
            }
            String verdict = switch (f.verdict()) {
                case REMOVE -> "Probably removable";
                case CHECK -> "Check";
                case KEEP_CHANGE_SCOPE -> "Keep - change scope";
                case KEEP -> "Keep - needed at run time";
                case DECLARE -> "Declare it";
            };
            String proof = f.proofStatus() == null ? "" : f.proofStatus()
                    + (f.proof() != null && f.proof().has("summary") ? ": " + f.proof().get("summary").asString() : "");
            r = row(sh, st, r, verdict, f.coordinate(), f.version(), f.module(), f.reason(), String.join(", ", f.removesJars()),
                    f.removesVulns().total() == 0 ? "none" : sev(f.removesVulns()), proof);
        }
        finish(sh, r, 8);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static String sev(SeverityCounts c) {
        return c.total() + "  (critical " + c.critical() + ", high " + c.high() + ", medium " + c.medium() + ", low " + c.low() + ")";
    }

    private static SeverityCounts minus(SeverityCounts a, SeverityCounts b) {
        return new SeverityCounts(Math.max(0, a.critical() - b.critical()), Math.max(0, a.high() - b.high()),
                Math.max(0, a.medium() - b.medium()), Math.max(0, a.low() - b.low()));
    }

    private static Sheet sheet(XSSFWorkbook wb, Styles st, String name, String[] headers, int[] widths) {
        Sheet sh = wb.createSheet(name);
        Row h = sh.createRow(0);
        h.setHeightInPoints(30);
        for (int i = 0; i < headers.length; i++) {
            cell(h, i, headers[i], st.header);
            sh.setColumnWidth(i, Math.min(255, widths[i]) * 256);
        }
        sh.createFreezePane(0, 1);
        return sh;
    }

    private static void finish(Sheet sh, int lastRow, int columns) {
        if (lastRow > 1) {
            sh.setAutoFilter(new CellRangeAddress(0, lastRow - 1, 0, columns - 1));
        }
    }

    private static int row(Sheet sh, Styles st, int r, Object... values) {
        fill(sh.createRow(r), values, st);
        return r + 1;
    }

    private static void fill(Row row, Object[] values, Styles st) {
        for (int i = 0; i < values.length; i++) {
            Object v = values[i];
            Cell c = row.createCell(i);
            if (v instanceof Number num) {
                c.setCellValue(num.doubleValue());
                c.setCellStyle(st.number);
            } else {
                String s = v == null ? "" : v.toString();
                c.setCellValue(s.length() > 32000 ? s.substring(0, 32000) : s);
                c.setCellStyle(st.wrap);
            }
        }
    }

    private static void cell(Row row, int i, String value, CellStyle style) {
        Cell c = row.createCell(i);
        c.setCellValue(value);
        c.setCellStyle(style);
    }

    /** The workbook's look: dark header, wrapped text, severity colours. */
    private static final class Styles {
        final CellStyle header;
        final CellStyle title;
        final CellStyle section;
        final CellStyle label;
        final CellStyle muted;
        final CellStyle wrap;
        final CellStyle number;
        final CellStyle bad;
        private final Map<String, CellStyle> severity = new LinkedHashMap<>();

        Styles(XSSFWorkbook wb) {
            Font white = wb.createFont();
            white.setBold(true);
            white.setColor(IndexedColors.WHITE.getIndex());
            header = wb.createCellStyle();
            ((XSSFCellStyle) header).setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0x1F, (byte) 0x3A, (byte) 0x5F}, null));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setFont(white);
            header.setWrapText(true);
            header.setVerticalAlignment(VerticalAlignment.CENTER);

            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 16);
            title = wb.createCellStyle();
            title.setFont(big);

            Font bold = wb.createFont();
            bold.setBold(true);
            section = wb.createCellStyle();
            section.setFont(bold);
            ((XSSFCellStyle) section).setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0xDC, (byte) 0xE8, (byte) 0xF5}, null));
            section.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            label = wb.createCellStyle();
            label.setFont(bold);
            label.setVerticalAlignment(VerticalAlignment.TOP);

            Font grey = wb.createFont();
            grey.setItalic(true);
            grey.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
            muted = wb.createCellStyle();
            muted.setFont(grey);

            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            wrap.setBorderBottom(BorderStyle.HAIR);
            number = wb.createCellStyle();
            number.cloneStyleFrom(wrap);
            number.setAlignment(HorizontalAlignment.RIGHT);
            bad = fill(wb, wrap, new byte[]{(byte) 0xF8, (byte) 0xD7, (byte) 0xDA});
            severity.put("CRITICAL", fill(wb, wrap, new byte[]{(byte) 0xF5, (byte) 0xB7, (byte) 0xB1}));
            severity.put("HIGH", fill(wb, wrap, new byte[]{(byte) 0xFA, (byte) 0xD7, (byte) 0xC0}));
            severity.put("MEDIUM", fill(wb, wrap, new byte[]{(byte) 0xFC, (byte) 0xEB, (byte) 0xB6}));
            severity.put("LOW", fill(wb, wrap, new byte[]{(byte) 0xDC, (byte) 0xE8, (byte) 0xF5}));
        }

        CellStyle severity(String s) {
            return severity.getOrDefault(s, wrap);
        }

        private static CellStyle fill(XSSFWorkbook wb, CellStyle base, byte[] rgb) {
            XSSFCellStyle c = wb.createCellStyle();
            c.cloneStyleFrom(base);
            c.setFillForegroundColor(new XSSFColor(rgb, null));
            c.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            return c;
        }
    }
}
