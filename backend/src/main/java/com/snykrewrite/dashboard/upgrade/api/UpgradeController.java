package com.snykrewrite.dashboard.upgrade.api;

import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.application.RewriteRecipeGenerator;
import com.snykrewrite.dashboard.upgrade.application.ChangeRiskService;
import com.snykrewrite.dashboard.upgrade.application.FixPlanRecipeGenerator;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService.UpgradeImpact;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService.UpgradeImpactRequest;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService.VersionCandidate;
import com.snykrewrite.dashboard.upgrade.application.UpgradePlanQueryService;
import com.snykrewrite.dashboard.upgrade.application.UpgradePlanQueryService.PlanRow;
import com.snykrewrite.dashboard.upgrade.intelligence.CompositeVulnerabilityIntelligence;
import com.snykrewrite.dashboard.upgrade.intelligence.IntelligenceSource;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
@RequestMapping("/api")
class UpgradeController {

    private final UpgradeImpactService impacts;
    private final UpgradePlanQueryService plans;
    private final RewriteRecipeGenerator recipes;
    private final ProjectService projects;
    private final CompositeVulnerabilityIntelligence intelligence;
    private final UpgradeGroupService fixPlans;
    private final FixPlanRecipeGenerator fixRecipes;
    private final ChangeRiskService risks;

    /** The plan without the changes the team decided against. */
    private static UpgradeGroupService.RepoFixPlan without(UpgradeGroupService.RepoFixPlan plan, List<String> skip) {
        if (skip == null || skip.isEmpty()) {
            return plan;
        }
        return new UpgradeGroupService.RepoFixPlan(plan.projectId(), plan.slug(), plan.javaRelease(), plan.javaSource(),
                plan.bootVersion(), plan.solutions().stream().filter(s -> !skip.contains(s.group().id())).toList(),
                plan.noFix(), plan.openNow(), plan.fixable());
    }

    UpgradeController(UpgradeImpactService impacts, UpgradePlanQueryService plans, RewriteRecipeGenerator recipes,
                      ProjectService projects, CompositeVulnerabilityIntelligence intelligence,
                      UpgradeGroupService fixPlans, FixPlanRecipeGenerator fixRecipes, ChangeRiskService risks) {
        this.risks = risks;
        this.impacts = impacts;
        this.plans = plans;
        this.recipes = recipes;
        this.projects = projects;
        this.intelligence = intelligence;
        this.fixPlans = fixPlans;
        this.fixRecipes = fixRecipes;
    }

    @GetMapping("/projects/{id}/upgrades")
    List<PlanRow> plan(@PathVariable long id) {
        projects.get(id);
        return plans.plan(id);
    }

    /** The repository's vulnerabilities as a few grouped solutions: Boot bump, release trains, parent upgrades. */
    @GetMapping("/projects/{id}/fix-plan")
    UpgradeGroupService.RepoFixPlan fixPlan(@PathVariable long id, @RequestParam(required = false) Integer java,
                                            @RequestParam(required = false) String boot) {
        projects.get(id);
        return fixPlans.plan(id, new UpgradeGroupService.Scenario(java, boot));
    }

    /** What each Java release and Spring Boot release would fix: the numbers behind the upgrade decisions. */
    @GetMapping("/projects/{id}/upgrade-scenarios")
    UpgradeGroupService.Scenarios scenarios(@PathVariable long id) {
        projects.get(id);
        return fixPlans.scenarios(id);
    }

    /** Whether the repository's code imports these jars, and which of its settings configure them. */
    @PostMapping("/projects/{id}/change-risk")
    List<ChangeRiskService.JarRisk> changeRisk(@PathVariable long id, @RequestBody @Size(max = 80) List<ChangeRiskService.JarRef> jars) {
        projects.get(id);
        return risks.assess(id, jars);
    }

    /** The fix plan as one OpenRewrite recipe, in roadmap order. */
    @GetMapping("/projects/{id}/fix-plan/rewrite.yml")
    ResponseEntity<String> fixPlanRecipe(@PathVariable long id,
                                         @RequestParam(defaultValue = "CURRENT_LINES") FixPlanRecipeGenerator.Scope scope,
                                         @RequestParam(required = false) Integer java, @RequestParam(required = false) String boot,
                                         @RequestParam(required = false) List<String> skip) {
        projects.get(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/yaml"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("rewrite.yml").build().toString())
                .body(fixRecipes.generate(without(fixPlans.plan(id, new UpgradeGroupService.Scenario(java, boot)), skip), scope));
    }

    @GetMapping("/projects/{id}/rewrite.yml")
    ResponseEntity<String> rewriteRecipe(@PathVariable long id,
                                         @RequestParam(defaultValue = "SAFE") RewriteRecipeGenerator.Selection selection) {
        var project = projects.get(id);
        String yml = recipes.generate(project, plans.plan(id), selection);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/yaml"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("rewrite.yml").build().toString())
                .body(yml);
    }

    /** Vulnerability net gain / loss of moving one package between two versions. */
    @GetMapping("/packages/impact")
    UpgradeImpact impact(@RequestParam @NotBlank String packageName, @RequestParam @NotBlank String from,
                         @RequestParam @NotBlank String to) {
        return impacts.assess(PackageCoordinate.parse(packageName, "maven"), from, to);
    }

    @PostMapping("/packages/impact/batch")
    List<UpgradeImpact> impacts(@RequestBody @Size(max = 200) List<UpgradeImpactRequest> requests) {
        return impacts.assessAll(requests);
    }

    /** Newer releases with their vulnerability counts: find the least risky version, not just the first fixed one. */
    @GetMapping("/packages/versions")
    List<VersionCandidate> versions(@RequestParam @NotBlank String packageName, @RequestParam @NotBlank String current) {
        return impacts.candidates(PackageCoordinate.parse(packageName, "maven"), current);
    }

    @GetMapping("/intelligence/sources")
    List<IntelligenceSource> sources() {
        return intelligence.enabledSources();
    }
}
