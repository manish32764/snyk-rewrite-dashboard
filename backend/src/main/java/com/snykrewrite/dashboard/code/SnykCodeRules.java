package com.snykrewrite.dashboard.code;

import java.util.Map;

/**
 * Remediation for the Snyk Code rules seen in the portfolio: what Snyk flags and the standard fix. Also given to
 * Claude as the fixing instruction, so every repository fixes a rule the same way.
 */
final class SnykCodeRules {

    record Rule(String cwe, String risk, String fix) {
    }

    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("SpringCSRF", new Rule("CWE-352", "CSRF protection is disabled (http.csrf().disable()), so a malicious page can submit requests with the user's session.",
                    "Keep CSRF enabled. For stateless token APIs, ignore CSRF only for those paths (csrf.ignoringRequestMatchers(\"/api/**\")) and keep it for cookie/session endpoints; for SPAs use CookieCsrfTokenRepository.withHttpOnlyFalse().")),
            Map.entry("PT", new Rule("CWE-23", "A file path is built from user input, so ../ sequences can read or write outside the intended folder.",
                    "Resolve against a fixed base directory, normalize, and reject when the result does not start with the base: Path p = base.resolve(name).normalize(); if (!p.startsWith(base)) throw ...; or accept only a file name (Paths.get(name).getFileName()).")),
            Map.entry("HardcodedPassword", new Rule("CWE-798", "A password is written in the source.",
                    "Read it from configuration or a secret store (@Value(\"${...}\"), environment variable); in tests use clearly fake values from test properties.")),
            Map.entry("NoHardcodedCredentials", new Rule("CWE-798", "Credentials are written in the source.",
                    "Move them to externalized configuration / a secret manager and inject them; never commit real secrets.")),
            Map.entry("NoHardcodedPasswords", new Rule("CWE-798", "A password is written in the source.",
                    "Move it to externalized configuration / a secret manager and inject it.")),
            Map.entry("InsecureHash", new Rule("CWE-916", "MD5/SHA-1 is used, which is broken for security purposes.",
                    "Use SHA-256 for integrity checks; for passwords use a password encoder (BCryptPasswordEncoder / Argon2PasswordEncoder). Keep MD5 only where it is not security-relevant and say so.")),
            Map.entry("Ssrf", new Rule("CWE-918", "A URL taken from user input is fetched by the server, so it can reach internal services.",
                    "Allow-list hosts and schemes (https only), resolve and reject private/loopback addresses, or map user input to predefined endpoints instead of passing a URL.")),
            Map.entry("XSS", new Rule("CWE-79", "User input is written into an HTML response without encoding.",
                    "Return data as JSON, or encode for the HTML context (HtmlUtils.htmlEscape / OWASP Encoder) before writing; set the correct Content-Type.")),
            Map.entry("Sqli", new Rule("CWE-89", "SQL is built by concatenating user input.",
                    "Use bind parameters (PreparedStatement, JdbcTemplate with ?, JPA named parameters); allow-list identifiers such as column names for ORDER BY.")),
            Map.entry("HttpResponseSplitting", new Rule("CWE-113", "User input is written into an HTTP header, so CR/LF can inject headers.",
                    "Strip or reject \\r and \\n before setting headers, or encode the value (URLEncoder for redirect/filename parameters).")),
            Map.entry("TooPermissiveCors", new Rule("CWE-942", "CORS allows any origin (*), possibly with credentials.",
                    "List the allowed origins from configuration (allowedOrigins / allowedOriginPatterns with exact hosts); never combine * with credentials.")),
            Map.entry("RegexInjection", new Rule("CWE-400", "A regular expression is built from user input (ReDoS / logic bypass).",
                    "Quote user input with Pattern.quote(...) or avoid regex; limit input length.")),
            Map.entry("UserControlledFormatString", new Rule("CWE-134", "A format string comes from user input.",
                    "Use a constant format string and pass the input as an argument (String.format(\"%s\", input)).")),
            Map.entry("ServerInformationExposure", new Rule("CWE-209", "Exception details or stack traces are returned to the client.",
                    "Log the exception server-side and return a generic message / error id.")),
            Map.entry("OR", new Rule("CWE-601", "A redirect target comes from user input (open redirect).",
                    "Redirect only to relative paths or allow-listed hosts.")),
            Map.entry("XXE", new Rule("CWE-611", "An XML parser resolves external entities.",
                    "Disable DTDs and external entities (setFeature(\"http://apache.org/xml/features/disallow-doctype-decl\", true)).")),
            Map.entry("Deserialization", new Rule("CWE-502", "Untrusted data is deserialized.",
                    "Avoid Java serialization of untrusted input; use JSON with explicit types, or an ObjectInputFilter allow-list.")),
            Map.entry("CommandInjection", new Rule("CWE-78", "A system command is built from user input.",
                    "Use ProcessBuilder with a fixed command and arguments as separate list elements; allow-list values.")),
            Map.entry("InsecureCipher", new Rule("CWE-327", "A weak cipher or mode is used (DES, ECB...).",
                    "Use AES/GCM/NoPadding with a random IV.")),
            Map.entry("InsecureTLSConfig", new Rule("CWE-295", "TLS certificate or host checks are disabled.",
                    "Remove trust-all managers / hostname verifiers; use the default SSL context.")),
            Map.entry("WebCookieMissesCallToSetHttpOnly", new Rule("CWE-1004", "A cookie is created without HttpOnly.",
                    "Call cookie.setHttpOnly(true) (and setSecure(true)).")),
            Map.entry("WebCookieSecureDisabledByDefault", new Rule("CWE-614", "A cookie is sent without the Secure flag.",
                    "Call cookie.setSecure(true).")),
            Map.entry("DOMXSS", new Rule("CWE-79", "User-controlled data reaches the DOM (innerHTML, document.write).",
                    "Use textContent / framework bindings, or sanitize with DOMPurify.")),
            Map.entry("HttpToHttps", new Rule("CWE-319", "Data is sent over plain HTTP.",
                    "Use https:// URLs.")),
            Map.entry("LogForging", new Rule("CWE-117", "User input is written to logs unescaped.",
                    "Strip CR/LF from user input before logging or use structured logging.")),
            Map.entry("TrustBoundaryViolation", new Rule("CWE-501", "Unvalidated input is stored in the session.",
                    "Validate input before putting it into the session.")),
            Map.entry("InsecureDefaultAesCipher", new Rule("CWE-327", "Cipher.getInstance(\"AES\") defaults to ECB.",
                    "Use AES/GCM/NoPadding.")),
            Map.entry("UseSecureRandom", new Rule("CWE-330", "java.util.Random is used for security values.",
                    "Use SecureRandom.")),
            Map.entry("DisablesCSRFProtection", new Rule("CWE-352", "CSRF protection is disabled.",
                    "Keep CSRF enabled; exempt only stateless token endpoints (csrf.ignoringRequestMatchers) and use CookieCsrfTokenRepository for browser clients.")),
            Map.entry("NonCryptoHardcodedSecret", new Rule("CWE-798", "A secret (token, key) is written in the source.",
                    "Move it to configuration / a secret manager and inject it.")),
            Map.entry("HardcodedNonCryptoSecret", new Rule("CWE-798", "A secret (token, key) is written in the source.",
                    "Move it to configuration / a secret manager and inject it.")),
            Map.entry("HardcodedSecret", new Rule("CWE-798", "A cryptographic key or secret is written in the source.",
                    "Load keys from a key store or secret manager; rotate the exposed one.")),
            Map.entry("InsecureCipherNoIntegrity", new Rule("CWE-327", "A cipher mode without integrity protection is used (CBC/ECB).",
                    "Use authenticated encryption: AES/GCM/NoPadding with a random 12-byte IV.")),
            Map.entry("InsecureAesWithBadPaddingCipher", new Rule("CWE-327", "AES with a padding-oracle prone mode is used.",
                    "Use AES/GCM/NoPadding.")),
            Map.entry("TooPermissiveTrustManager", new Rule("CWE-295", "A TrustManager accepts every certificate.",
                    "Remove the trust-all manager; trust the default store or a pinned custom store.")),
            Map.entry("TooPermissiveHostnameVerifier", new Rule("CWE-297", "A HostnameVerifier accepts every host.",
                    "Remove it and use the default hostname verification.")),
            Map.entry("Reflection", new Rule("CWE-470", "A class or method is chosen by name from user input.",
                    "Map user input to an allow-list of classes/methods instead of loading by name.")),
            Map.entry("WebCookieMissesCallToSetSecure", new Rule("CWE-614", "A cookie is sent without the Secure flag.",
                    "Call cookie.setSecure(true) (and setHttpOnly(true)).")),
            Map.entry("UsageOfUnencryptedSocket", new Rule("CWE-319", "A plain socket sends data unencrypted.",
                    "Use SSLSocketFactory / TLS.")),
            Map.entry("PrototypePollution", new Rule("CWE-1321", "User input can set __proto__/constructor properties.",
                    "Reject those keys or use Object.create(null)/Map for user-keyed objects.")),
            Map.entry("ReturnsPassword", new Rule("CWE-200", "A password (hash) is returned to the client.",
                    "Exclude password fields from responses (@JsonIgnore / a response DTO).")),
            Map.entry("CodeInjection", new Rule("CWE-94", "User input is evaluated as code.",
                    "Never evaluate user input; parse it as data or use an allow-list.")),
            Map.entry("IndirectCommandInjection", new Rule("CWE-78", "Data from a file or environment builds a system command.",
                    "Pass arguments as separate list elements to ProcessBuilder and validate them.")),
            Map.entry("MassAssignment", new Rule("CWE-915", "A request body binds directly to a persistent entity.",
                    "Bind to a DTO with only the editable fields, then copy them to the entity.")),
            Map.entry("ImproperCodeSanitization", new Rule("CWE-116", "Data is written into generated code without escaping.",
                    "Escape for the target context or serialize as JSON.")),
            Map.entry("InsufficientPostmessageValidation", new Rule("CWE-20", "postMessage data is used without checking the origin.",
                    "Check event.origin against an allow-list before using event.data.")),
            Map.entry("TLS", new Rule("CWE-326", "An old TLS/SSL protocol version is enabled.",
                    "Use TLSv1.2+ only.")),
            Map.entry("InsecureSecret", new Rule("CWE-330", "A secret (token, key, captcha value) is made with a predictable random generator.",
                    "Use SecureRandom (or UUID.randomUUID() for identifiers) instead of java.util.Random / Math.random().")),
            Map.entry("InsecureRandomData", new Rule("CWE-330", "Security values come from a predictable random generator.",
                    "Use SecureRandom.")),
            Map.entry("ServerLeak", new Rule("CWE-200", "Server internals (versions, stack traces) are exposed.",
                    "Hide server version headers and return generic error messages.")),
            Map.entry("InsecureXmlParser", new Rule("CWE-611", "An XML parser resolves external entities.",
                    "Disable DTDs and external entities on the parser factory.")),
            Map.entry("TarSlip", new Rule("CWE-22", "Archive entries are extracted without checking their path.",
                    "Normalize each entry path and reject entries outside the target directory.")),
            Map.entry("TooSmallRsaKeySizeUsed", new Rule("CWE-326", "An RSA key shorter than 2048 bits is used.",
                    "Use at least 2048-bit (preferably 3072-bit) RSA keys.")),
            Map.entry("LdapInjection", new Rule("CWE-90", "An LDAP query is built from user input.",
                    "Escape user input with an LDAP encoder or use parameterised filters.")),
            Map.entry("Xpath", new Rule("CWE-643", "An XPath query is built from user input.",
                    "Use XPath variables instead of string concatenation.")),
            Map.entry("JwtVerificationBypass", new Rule("CWE-347", "A JWT is parsed without verifying its signature.",
                    "Always verify signatures (parseClaimsJws / a verifying parser with the key).")),
            Map.entry("TimingAttack", new Rule("CWE-208", "Secrets are compared with a non-constant-time comparison.",
                    "Use MessageDigest.isEqual for secret comparison.")));

    private SnykCodeRules() {
    }

    /** Rule id such as {@code java/PT/test} or {@code javascript/DOMXSS}. */
    static Rule of(String ruleId) {
        if (ruleId == null) {
            return null;
        }
        String[] parts = ruleId.split("/");
        return parts.length >= 2 ? RULES.get(parts[1]) : RULES.get(ruleId);
    }

    static boolean inTests(String ruleId, String file) {
        return ruleId != null && ruleId.endsWith("/test") || file != null && (file.contains("/src/test/") || file.startsWith("src/test/"));
    }
}
