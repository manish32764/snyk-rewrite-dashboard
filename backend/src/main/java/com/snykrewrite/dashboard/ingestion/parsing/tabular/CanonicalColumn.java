package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import java.util.List;
import java.util.Locale;

/**
 * Canonical fields a tabular report can carry, each with the header spellings we accept. Headers are compared
 * after normalisation (lower case, letters and digits only), so "Snyk advisory (link)" == "snykadvisorylink".
 * Aliases are ordered by preference: when several columns match, the earliest alias wins.
 */
public enum CanonicalColumn {
    PROJECT("repository", "repo", "project", "projectname", "repositoryname", "application", "app"),
    MODULE("module", "subproject", "modulename", "displaytargetfile", "targetfile"),
    BUILD_TOOL("buildtool", "packagemanager"),
    SEVERITY("severity", "issueseverity", "sev", "level"),
    TITLE("vulnerability", "title", "issuetitle", "vulnerabilitytitle", "finding", "issue", "issuetype"),
    ADVISORY_ID("snykadvisorylink", "snykid", "issueid", "vulnerabilityid", "vulnid", "advisoryid", "snykadvisory", "id"),
    PACKAGE("vulnerablepackage", "package", "packagename", "library", "component", "dependency", "artifact"),
    INSTALLED_VERSION("currentversion", "installedversion", "version", "packageversion", "vulnerableversion"),
    RECOMMENDED_VERSION("recommendedversion", "targetversion", "fixversion", "upgradeto", "remediationversion"),
    FIXED_VERSIONS("allfixedversions", "fixedin", "fixedversions", "fixedinversions"),
    CVE("cve", "cves", "cveid", "cveids"),
    CWE("cwe", "cwes", "cweid"),
    CVSS("cvssscore", "cvss", "score", "cvssv3", "cvssv4"),
    DIRECT("directortransitive", "dependencytype", "direct", "isdirect"),
    INTRODUCED_THROUGH("broughtinby", "introducedthrough", "introducedby", "from"),
    UPGRADE_PATH("snykupgradepath", "upgradepath", "snykupgradepathforparentdependency"),
    FILE_PATH("fullfilepath", "filepath", "file", "path", "location", "classfile"),
    LINE("line", "linenumber", "startline"),
    RULE("snykrule", "rule", "ruleid", "checkid"),
    STATUS("status", "state");

    private final List<String> aliases;

    CanonicalColumn(String... aliases) {
        this.aliases = List.of(aliases);
    }

    public List<String> aliases() {
        return aliases;
    }

    public static String normalizeHeader(String header) {
        return header == null ? "" : header.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
