package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The twin app: a minimal Spring Boot application with the repository's library combination - as it will be after a
 * step - and the repository's relevant container / web settings. Claude designs it (which dependencies, which
 * settings, which auto-configurations to switch off because they need external services, which requests to send);
 * every line of code that runs is generated here from fixed templates.
 * <p>
 * Proves the library combination resolves, wires and starts, and that the web container still accepts the requests
 * the repository depends on. It cannot prove anything about the repository's own code.
 */
final class TwinApp {

    private static final Pattern COORD = Pattern.compile("[A-Za-z0-9_.\\-]+");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9_.+\\-]+");
    private static final Pattern PROPERTY_KEY = Pattern.compile("[a-z0-9][a-z0-9.\\-\\[\\]]*");
    private static final Pattern CLASS_NAME = Pattern.compile("[A-Za-z0-9_.$]+");
    private static final Pattern SECRETS = Pattern.compile("(?i).*(password|secret|token|credential|private|key-store|keystore|api-key|apikey|access-key).*");
    private static final int MAX_DEPENDENCIES = 25;
    private static final int MAX_PROBES = 8;
    private static final long MAX_UPLOAD = 60L * 1024 * 1024;

    /** What Claude decided, after validation. */
    record Spec(String springBootVersion, String module, List<Map<String, String>> dependencies, List<String> excludes,
                Map<String, String> properties, List<Probe> probes, String notes, List<String> dropped) {
    }

    record Probe(String name, String kind, long size, int expectStatus, String why) {
    }

    record ProbeResult(String name, String kind, long size, int expectStatus, Integer status, long ms, boolean pass,
                       String why, String error) {
    }

    private TwinApp() {
    }

    static String specPrompt(String slug, StepState state, Integer javaRelease) {
        StringBuilder p = new StringBuilder();
        p.append("# Task: design a twin app to prove one upgrade step of repository `").append(slug).append("`\n\n")
                .append("The current directory is the repository (read-only: use Read, Grep, Glob; do not modify anything). ")
                .append("The dashboard will build a minimal Spring Boot application - the *twin* - with this repository's ")
                .append("library combination AS IT WILL BE AFTER the step below, start it, and send HTTP requests to it. ")
                .append("Your job is to decide what goes into the twin so that it reproduces how THIS repository uses those libraries.\n\n")
                .append("## The step (and what it builds on)\n");
        state.chain().forEach(s -> p.append("- ").append(s.group().action()).append('\n'));
        p.append("\nResulting build changes:\n");
        state.describe().forEach(d -> p.append("- ").append(d).append('\n'));
        p.append("\nJars that change:\n");
        state.chain().forEach(s -> s.group().members().stream().limit(25).forEach(m -> p.append("- ").append(m.packageName()).append(' ')
                .append(m.fromVersion()).append(" -> ").append(m.toVersion() == null ? "(moves with its parent)" : m.toVersion()).append('\n')));
        p.append("\nRepository Java release: ").append(javaRelease == null ? "unknown" : javaRelease).append("\n\n")
                .append("""
                        ## What the twin already contains (fixed, you cannot change it)
                        - Parent: spring-boot-starter-parent at the Boot version after the step (or the repository's current Boot version).
                        - spring-boot-starter-web, plus the version overrides above.
                        - A probe controller with exactly these endpoints:
                          - GET  /twin/ping                  -> "ok"
                          - GET  /twin/params?p0=..&p1=..    -> number of request parameters received
                          - POST /twin/upload (multipart, field "file") -> size of the uploaded file
                          - POST /twin/json (application/json object) -> echoes the object (Jackson round trip)

                        ## What you decide
                        1. springBootVersion: the repository's CURRENT Spring Boot version (from its parent / BOM import).
                        2. module: the repository module whose runtime configuration is most relevant to the changed jars.
                        3. dependencies: public Maven Central artifacts the repository's runtime uses together with the changed
                           jars (starters, Jackson modules, web-related libraries...). No project modules, no JDBC drivers, no
                           test dependencies. version = null when Spring Boot manages it. At most 20.
                        4. excludeAutoConfiguration: fully qualified auto-configuration classes to switch off because they
                           need an external service the twin does not have (DataSource, Redis, MongoDB, RabbitMQ, Elasticsearch,
                           Mail...) or would otherwise fail without project classes.
                        5. properties: the repository's settings that affect the changed libraries and the web container (e.g.
                           server.*, spring.servlet.multipart.*, spring.jackson.*, spring.mvc.*). Copy real values from the
                           repository's application*.yml/properties. NEVER include passwords, secrets, tokens, hosts or URLs.
                        6. probes: up to 6 requests against the endpoints above that exercise what this repository relies on.
                           kind = PING | PARAMS | MULTIPART | JSON; size = parameter count (PARAMS), bytes (MULTIPART, at most
                           50 MB) or number of fields (JSON); expectStatus = the HTTP status this repository's settings should give
                           (e.g. an upload just under its max-file-size -> 200, just over -> 413 or 500).

                        ## Answer format (strict)
                        Reply with ONE fenced ```json block and nothing else:
                        {"springBootVersion": string, "module": string,
                         "dependencies": [{"groupId": string, "artifactId": string, "version": string|null}],
                         "excludeAutoConfiguration": [string],
                         "properties": {string: string},
                         "probes": [{"name": string, "kind": "PING"|"PARAMS"|"MULTIPART"|"JSON", "size": number, "expectStatus": number, "why": string}],
                         "notes": string}
                        Keep it short: inspect only the build files and the configuration files you need.
                        """);
        return p.toString();
    }

    /** Validates Claude's answer; anything unsafe or malformed is dropped and listed. */
    static Spec spec(JsonNode n) {
        List<String> dropped = new ArrayList<>();
        String boot = text(n, "springBootVersion");
        if (boot != null && !VERSION.matcher(boot).matches()) {
            dropped.add("springBootVersion " + boot);
            boot = null;
        }
        List<Map<String, String>> deps = new ArrayList<>();
        for (JsonNode d : n.path("dependencies")) {
            String g = text(d, "groupId");
            String a = text(d, "artifactId");
            String v = text(d, "version");
            if (g == null || a == null || !COORD.matcher(g).matches() || !COORD.matcher(a).matches()
                    || v != null && !VERSION.matcher(v).matches() || deps.size() >= MAX_DEPENDENCIES
                    || g.startsWith("com.snykrewrite") || "spring-boot-starter-web".equals(a)) {
                dropped.add("dependency " + g + ":" + a);
                continue;
            }
            Map<String, String> dep = new LinkedHashMap<>();
            dep.put("groupId", g);
            dep.put("artifactId", a);
            if (v != null && !v.isBlank()) {
                dep.put("version", v);
            }
            deps.add(dep);
        }
        List<String> excludes = new ArrayList<>();
        for (JsonNode e : n.path("excludeAutoConfiguration")) {
            String c = e.asString("");
            if (CLASS_NAME.matcher(c).matches() && c.contains(".")) {
                excludes.add(c);
            } else {
                dropped.add("exclude " + c);
            }
        }
        Map<String, String> props = new LinkedHashMap<>();
        n.path("properties").properties().forEach(e -> {
            String k = e.getKey();
            String v = e.getValue().isValueNode() ? e.getValue().asString("") : e.getValue().toString();
            if (!PROPERTY_KEY.matcher(k).matches() || SECRETS.matcher(k).matches() || v.length() > 300
                    || v.contains("\n") || v.matches("(?i).*(://|jdbc:).*") || k.startsWith("spring.autoconfigure")
                    || k.startsWith("server.port") || k.startsWith("server.ssl") || k.startsWith("spring.datasource")) {
                dropped.add("property " + k);
            } else {
                props.put(k, v);
            }
        });
        List<Probe> probes = new ArrayList<>();
        for (JsonNode pr : n.path("probes")) {
            String kind = text(pr, "kind") == null ? "" : text(pr, "kind").toUpperCase(Locale.ROOT);
            long size = Math.max(0, pr.path("size").asLong(0));
            int expect = pr.path("expectStatus").asInt(200);
            if (!List.of("PING", "PARAMS", "MULTIPART", "JSON").contains(kind) || probes.size() >= MAX_PROBES
                    || kind.equals("MULTIPART") && size > MAX_UPLOAD || kind.equals("PARAMS") && size > 20_000
                    || kind.equals("JSON") && size > 100_000 || expect != 0 && (expect < 100 || expect > 599)) {
                dropped.add("probe " + text(pr, "name"));
                continue;
            }
            probes.add(new Probe(text(pr, "name") == null ? kind : text(pr, "name"), kind, size, expect, text(pr, "why")));
        }
        if (probes.stream().noneMatch(p -> p.kind().equals("PING"))) {
            probes.addFirst(new Probe("Application responds", "PING", 0, 200, "the twin started and serves requests"));
        }
        return new Spec(boot, text(n, "module"), deps, excludes, props, probes, text(n, "notes"), dropped);
    }

    /** Writes the twin project into {@code dir}. */
    /** Web server of the twin, and fixed additions that let it start without external services. */
    record Options(String webStarter, String container, boolean permitAllSecurity, boolean embeddedDatabase) {
        static final Options DEFAULT = new Options("spring-boot-starter-web", "tomcat", false, false);
    }

    static void generate(Path dir, String bootVersion, int javaRelease, StepState state, Spec spec) throws IOException {
        generate(dir, bootVersion, javaRelease, state.properties(), state.managed(), spec, Options.DEFAULT);
    }

    static void generate(Path dir, String bootVersion, int javaRelease, Map<String, String> overrides,
                         Map<String, String> pins, Spec spec, Options options) throws IOException {
        StringBuilder props = new StringBuilder();
        overrides.forEach((k, v) -> props.append("    <").append(k).append('>').append(v).append("</").append(k).append(">\n"));
        StringBuilder managed = new StringBuilder();
        pins.forEach((ga, v) -> {
            String[] p = ga.split(":", 2);
            if (p.length == 2 && COORD.matcher(p[0]).matches() && COORD.matcher(p[1]).matches() && VERSION.matcher(v).matches()) {
                managed.append("      <dependency><groupId>").append(p[0]).append("</groupId><artifactId>").append(p[1])
                        .append("</artifactId><version>").append(v).append("</version></dependency>\n");
            }
        });
        boolean tomcat = "tomcat".equals(options.container());
        StringBuilder deps = new StringBuilder("    <dependency><groupId>org.springframework.boot</groupId><artifactId>" + options.webStarter() + "</artifactId>"
                + (tomcat ? "" : "<exclusions><exclusion><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-tomcat</artifactId></exclusion></exclusions>")
                + "</dependency>\n");
        if (!tomcat) {
            deps.append("    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-")
                    .append(options.container()).append("</artifactId></dependency>\n");
        }
        if (options.embeddedDatabase()) {
            deps.append("    <dependency><groupId>com.h2database</groupId><artifactId>h2</artifactId><scope>runtime</scope></dependency>\n");
        }
        spec.dependencies().forEach(d -> deps.append("    <dependency><groupId>").append(d.get("groupId")).append("</groupId><artifactId>")
                .append(d.get("artifactId")).append("</artifactId>")
                .append(d.containsKey("version") ? "<version>" + d.get("version") + "</version>" : "").append("</dependency>\n"));
        String pom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>%s</version>
                    <relativePath/>
                  </parent>
                  <groupId>twin</groupId>
                  <artifactId>twin</artifactId>
                  <version>1</version>
                  <properties>
                    <java.version>%d</java.version>
                %s  </properties>
                  <dependencyManagement>
                    <dependencies>
                %s    </dependencies>
                  </dependencyManagement>
                  <dependencies>
                %s  </dependencies>
                  <build>
                    <finalName>twin</finalName>
                    <plugins>
                      <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
                    </plugins>
                  </build>
                </project>
                """.formatted(bootVersion, javaRelease, props, managed, deps);
        Files.writeString(dir.resolve("pom.xml"), pom, StandardCharsets.UTF_8);
        Path src = Files.createDirectories(dir.resolve("src/main/java/twin"));
        Files.writeString(src.resolve("TwinApplication.java"), """
                package twin;

                import org.springframework.boot.SpringApplication;
                import org.springframework.boot.autoconfigure.SpringBootApplication;

                @SpringBootApplication
                public class TwinApplication {
                    public static void main(String[] args) {
                        SpringApplication.run(TwinApplication.class, args);
                    }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(src.resolve("TwinProbeController.java"), """
                package twin;

                import java.util.Map;
                import org.springframework.util.MultiValueMap;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.PostMapping;
                import org.springframework.web.bind.annotation.RequestBody;
                import org.springframework.web.bind.annotation.RequestParam;
                import org.springframework.web.bind.annotation.RestController;
                import org.springframework.web.multipart.MultipartFile;

                @RestController
                public class TwinProbeController {
                    @GetMapping("/twin/ping")
                    public String ping() { return "ok"; }

                    @GetMapping("/twin/params")
                    public int params(@RequestParam MultiValueMap<String, String> params) { return params.size(); }

                    @PostMapping("/twin/upload")
                    public long upload(@RequestParam("file") MultipartFile file) { return file.getSize(); }

                    @PostMapping("/twin/json")
                    public Map<String, Object> json(@RequestBody Map<String, Object> body) { return body; }
                }
                """, StandardCharsets.UTF_8);
        if (options.permitAllSecurity()) {
            Files.writeString(src.resolve("TwinSecurityConfig.java"), """
                    package twin;

                    import org.springframework.context.annotation.Bean;
                    import org.springframework.context.annotation.Configuration;
                    import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                    import org.springframework.security.web.SecurityFilterChain;

                    /** The twin tests libraries, not access rules: every probe is allowed through the real filter chain. */
                    @Configuration
                    public class TwinSecurityConfig {
                        @Bean
                        public SecurityFilterChain twinChain(HttpSecurity http) throws Exception {
                            http.authorizeHttpRequests(a -> a.anyRequest().permitAll()).csrf(c -> c.disable());
                            return http.build();
                        }
                    }
                    """, StandardCharsets.UTF_8);
        }
        Path res = Files.createDirectories(dir.resolve("src/main/resources"));
        StringBuilder app = new StringBuilder("# Generated twin configuration\nspring.main.banner-mode=off\n");
        if (!spec.excludes().isEmpty()) {
            app.append("spring.autoconfigure.exclude=").append(String.join(",", spec.excludes())).append('\n');
        }
        spec.properties().forEach((k, v) -> app.append(k).append('=').append(v.replace("\\", "\\\\")).append('\n'));
        Files.writeString(res.resolve("application.properties"), app, StandardCharsets.UTF_8);
    }

    static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    static boolean bootAtLeast3(String boot) {
        return ArtifactVersion.of(boot).major() >= 3;
    }

    /** Sends every probe; a probe passes when the status matches (any 2xx counts for an expected 200). */
    static List<ProbeResult> probe(int port, List<Probe> probes, Consumer<String> progress) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        List<ProbeResult> out = new ArrayList<>();
        String base = "http://127.0.0.1:" + port;
        for (Probe p : probes) {
            progress.accept("Twin app: probe \"" + p.name() + "\"");
            long start = System.nanoTime();
            try {
                HttpRequest req = switch (p.kind()) {
                    case "PARAMS" -> {
                        StringBuilder q = new StringBuilder();
                        for (int i = 0; i < Math.max(1, p.size()); i++) {
                            q.append(i == 0 ? "" : "&").append('p').append(i).append("=v");
                        }
                        yield HttpRequest.newBuilder(URI.create(base + "/twin/params?" + q)).timeout(Duration.ofSeconds(60)).GET().build();
                    }
                    case "MULTIPART" -> {
                        String boundary = "----twin" + System.nanoTime();
                        byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"probe.bin\"\r\n"
                                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
                        byte[] body = new byte[(int) (head.length + p.size() + tail.length)];
                        System.arraycopy(head, 0, body, 0, head.length);
                        java.util.Arrays.fill(body, head.length, head.length + (int) p.size(), (byte) 'x');
                        System.arraycopy(tail, 0, body, head.length + (int) p.size(), tail.length);
                        yield HttpRequest.newBuilder(URI.create(base + "/twin/upload")).timeout(Duration.ofSeconds(120))
                                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
                    }
                    case "JSON" -> {
                        StringBuilder json = new StringBuilder("{");
                        for (int i = 0; i < Math.max(1, p.size()); i++) {
                            json.append(i == 0 ? "" : ",").append("\"f").append(i).append("\":\"value ").append(i).append('"');
                        }
                        json.append('}');
                        yield HttpRequest.newBuilder(URI.create(base + "/twin/json")).timeout(Duration.ofSeconds(60))
                                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.toString())).build();
                    }
                    default -> HttpRequest.newBuilder(URI.create(base + "/twin/ping")).timeout(Duration.ofSeconds(30)).GET().build();
                };
                HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
                int status = res.statusCode();
                boolean pass = p.expectStatus() == 0 ? status >= 400
                        : status == p.expectStatus() || p.expectStatus() == 200 && status >= 200 && status < 300;
                out.add(new ProbeResult(p.name(), p.kind(), p.size(), p.expectStatus(), status, (System.nanoTime() - start) / 1_000_000, pass, p.why(), null));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                // A rejected oversized upload may surface as a reset connection: count it as the server refusing it.
                boolean refused = (p.expectStatus() == 0 || p.expectStatus() >= 400) && p.kind().equals("MULTIPART");
                out.add(new ProbeResult(p.name(), p.kind(), p.size(), p.expectStatus(), null, (System.nanoTime() - start) / 1_000_000,
                        refused, p.why(), e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage())));
            }
        }
        return out;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asString(null);
    }
}
