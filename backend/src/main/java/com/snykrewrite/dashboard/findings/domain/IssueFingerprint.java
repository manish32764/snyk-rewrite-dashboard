package com.snykrewrite.dashboard.findings.domain;

import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Stable identity of an issue across scans.
 * <ul>
 *   <li>Dependency: module + advisory + package, deliberately <em>without</em> the installed version, so moving
 *       from a vulnerable version to another still-vulnerable one keeps the same issue open.</li>
 *   <li>Code: module + rule + file + line.</li>
 * </ul>
 */
public final class IssueFingerprint {

    private IssueFingerprint() {
    }

    public static String of(NormalizedFinding f) {
        String identity = switch (f.type()) {
            case DEPENDENCY -> String.join("|", "D", f.module(), advisoryKey(f), f.pkg().ecosystem(),
                    f.pkg().displayName());
            case CODE -> String.join("|", "C", f.module(), f.ruleId() != null ? f.ruleId() : f.title(),
                    f.filePath() == null ? "" : f.filePath().replace('\\', '/'),
                    f.lineNumber() == null ? "" : f.lineNumber().toString());
        };
        return sha256(identity.toLowerCase(Locale.ROOT));
    }

    /** Snyk id when present; otherwise the CVE set; otherwise the title. */
    public static String advisoryKey(NormalizedFinding f) {
        if (f.advisoryId() != null) {
            return f.advisoryId();
        }
        if (!f.cveIds().isEmpty()) {
            return String.join(",", f.cveIds().stream().sorted().toList());
        }
        return "title:" + f.title();
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the JDK specification", e);
        }
    }
}
