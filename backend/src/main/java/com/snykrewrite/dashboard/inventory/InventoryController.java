package com.snykrewrite.dashboard.inventory;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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

@RestController
@RequestMapping("/api")
class InventoryController {

    private final InventoryService inventory;
    private final JarSearchService jars;
    private final SnykVersionVulnsService snyk;
    private final JarExplorerService explorer;
    private final VulnerabilityExportService export;

    InventoryController(InventoryService inventory, JarSearchService jars, SnykVersionVulnsService snyk, JarExplorerService explorer,
                        VulnerabilityExportService export) {
        this.export = export;
        this.inventory = inventory;
        this.jars = jars;
        this.snyk = snyk;
        this.explorer = explorer;
    }

    record VersionsRequest(@NotNull String coordinate, @NotNull @Size(max = 200) List<String> versions) {
    }

    /** Stored Snyk vulnerabilities of these versions (security.snyk.io), without fetching. */
    @PostMapping("/jars/snyk")
    List<SnykVersionVulnsService.VersionVulns> snykStored(@RequestBody @Validated VersionsRequest body) {
        return snyk.stored(body.coordinate(), body.versions());
    }

    /** Fetches these versions from Snyk's vulnerability database now (up to 60), then returns them. */
    @PostMapping("/jars/snyk/refresh")
    List<SnykVersionVulnsService.VersionVulns> snykRefresh(@RequestBody @Validated VersionsRequest body) {
        return snyk.refresh(body.coordinate(), body.versions());
    }

    /** Jar names matching the text, most used first. */
    @GetMapping("/jars/suggest")
    List<java.util.Map<String, Object>> suggest(@RequestParam String q) {
        return q.isBlank() ? List.of() : jars.suggest(q);
    }

    /** The versions of one jar in the portfolio. */
    @GetMapping("/jars/versions")
    List<java.util.Map<String, Object>> versions(@RequestParam String coordinate) {
        return jars.versions(coordinate);
    }

    /** Every repository running the jar (version: exact or same a.b line), how it gets there, its Spring and frameworks. */
    @GetMapping("/jars/search")
    List<JarSearchService.Hit> search(@RequestParam String coordinate, @RequestParam(required = false) String version,
                                      @RequestParam(defaultValue = "false") boolean forcedOnly) {
        return jars.search(coordinate, version, forcedOnly);
    }

    record ForcedRequest(String springBoot, @NotNull @Size(max = 200) List<JarSearchService.JarRef> jars) {
    }

    /** For jar versions this repository forces: other repositories forcing the same version on the same Spring. */
    @PostMapping("/projects/{id}/forced-elsewhere")
    List<JarSearchService.ForcedElsewhere> forcedElsewhere(@PathVariable long id, @RequestBody @Validated ForcedRequest body) {
        return jars.forcedElsewhere(id, body.springBoot() == null || body.springBoot().isBlank() || "current".equals(body.springBoot()) ? null : body.springBoot(), body.jars());
    }

    // ------------------------------------------------------------------------------------------- jar explorer

    /** Every jar the portfolio runs, with its family, Snyk vulnerabilities and recommendations. */
    @GetMapping("/jars/catalog")
    List<JarExplorerService.CatalogEntry> catalog() {
        return explorer.catalog();
    }

    /** A jar version's dependency tree: what brings it in and what it brings in, vulnerabilities on every node. */
    @GetMapping("/jars/tree")
    JarExplorerService.Tree tree(@RequestParam String coordinate, @RequestParam(required = false) String version) {
        return explorer.tree(coordinate, version);
    }

    /** Every version in use or recommended, with its own and brought-in vulnerabilities (for the version chart). */
    @GetMapping("/jars/landscape")
    List<JarExplorerService.LandscapePoint> landscape(@RequestParam String coordinate) {
        return explorer.landscape(coordinate);
    }

    /** Every version of a jar (coordinate) or framework (family) in use, with own + brought-in vulnerabilities. */
    @GetMapping("/jars/rollup")
    List<JarExplorerService.RollupVersion> rollup(@RequestParam(required = false) String family,
                                                  @RequestParam(required = false) String coordinate) {
        return explorer.rollup(family, coordinate);
    }

    /** The vulnerable jars (own and brought in) that make up one version's roll-up, with their advisories. */
    @GetMapping("/jars/rollup/detail")
    List<JarExplorerService.RollupJar> rollupDetail(@RequestParam(required = false) String family,
                                                    @RequestParam(required = false) String coordinate,
                                                    @RequestParam String version) {
        return explorer.rollupDetail(family, coordinate, version);
    }

    /** Every family and jar version with vulnerabilities, as one zip of JSON trees plus index.json. */
    @GetMapping("/jars/rollup/export-all")
    ResponseEntity<org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody> rollupExportAll() {
        String file = "jar-vulnerabilities-" + java.time.LocalDate.now() + ".zip";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file).build().toString())
                .contentType(org.springframework.http.MediaType.parseMediaType("application/zip"))
                .body(out -> export.exportAll(out));
    }

    /** A family's (or jar's) vulnerability tree at one version as a JSON file (jar-vulnerability-tree/1), for Claude. */
    @GetMapping("/jars/rollup/export")
    ResponseEntity<VulnerabilityExportService.Document> rollupExport(@RequestParam(required = false) String family,
                                                                     @RequestParam(required = false) String coordinate,
                                                                     @RequestParam String version) {
        String base = coordinate != null && !coordinate.isBlank() ? coordinate.substring(coordinate.indexOf(':') + 1) : family;
        String file = (base + "-" + version).toLowerCase().replaceAll("[^a-z0-9.-]+", "-") + ".vulnerabilities.json";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file).build().toString())
                .body(export.export(family, coordinate, version));
    }

    /** One version's roll-up as a tree with every subtotal computed: root jars -> brought-in families -> jars. */
    @GetMapping("/jars/rollup/breakdown")
    JarExplorerService.BreakdownNode rollupBreakdown(@RequestParam(required = false) String family,
                                                     @RequestParam(required = false) String coordinate,
                                                     @RequestParam String version) {
        return explorer.rollupBreakdown(family, coordinate, version);
    }

    record CompareRequest(@NotNull String coordinate, @NotNull @Size(min = 1, max = 6) List<String> versions) {
    }

    /** Versions side by side, including every jar each one brings in. */
    @PostMapping("/jars/compare")
    List<JarExplorerService.CompareColumn> compare(@RequestBody @Validated CompareRequest body) {
        return explorer.compare(body.coordinate(), body.versions());
    }

    record FetchRequest(@NotNull @Size(max = 500) List<JarSearchService.JarRef> jars) {
    }

    /** Fetches jar versions not yet known from Snyk's vulnerability database (up to 60 per call). */
    @PostMapping("/jars/snyk/fetch-missing")
    java.util.Map<String, Integer> fetchMissing(@RequestBody @Validated FetchRequest body) {
        return java.util.Map.of("fetched", snyk.fetchMissing(body.jars()));
    }

    @PostMapping("/jars/explorer/reload")
    void reload() {
        explorer.invalidate();
    }

    @GetMapping("/inventory/status")
    InventoryService.Status status() {
        return inventory.status();
    }

    /** Resolves every repository's dependency tree in the background (only the missing ones unless {@code all}). */
    @PostMapping("/inventory/refresh")
    InventoryService.Status refresh(@RequestParam(defaultValue = "false") boolean all) {
        return inventory.refresh(all);
    }

    record EvidenceRequest(@NotNull @Size(max = 200) List<InventoryService.JarRef> jars) {
    }

    /** Where else an overridden jar version already runs, and which Spring Boot releases ship it. */
    @PostMapping("/projects/{id}/override-evidence")
    List<InventoryService.Evidence> evidence(@PathVariable long id, @RequestBody @Validated EvidenceRequest body) {
        return inventory.evidence(id, body.jars());
    }
}
