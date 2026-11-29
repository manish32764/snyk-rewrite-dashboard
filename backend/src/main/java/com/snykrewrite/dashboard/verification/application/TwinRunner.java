package com.snykrewrite.dashboard.verification.application;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Generates, builds, starts and probes one twin app - shared by per-repository twin checks and portfolio reference
 * apps, so both prove exactly the same things in exactly the same way.
 */
@Component
class TwinRunner {

    /** What a twin run established; {@code result} is merged into the caller's result document. */
    record Outcome(String verdict, String summary, Map<String, Object> result, String logTail) {
    }

    private final BuildTools tools;

    TwinRunner(BuildTools tools) {
        this.tools = tools;
    }

    Outcome run(Path dir, String boot, int javaRelease, Map<String, String> overrides, Map<String, String> pins,
                TwinApp.Spec spec, TwinApp.Options options, String passSummary, Consumer<String> progress) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        Path jdk = tools.jdkFor(javaRelease);
        result.put("bootVersion", boot);
        result.put("javaRelease", javaRelease);
        result.put("jdk", jdk.getFileName().toString());
        result.put("container", options.container());

        TwinApp.generate(dir, boot, javaRelease, overrides, pins, spec, options);
        result.put("pom", Files.readString(dir.resolve("pom.xml")));
        result.put("applicationProperties", Files.readString(dir.resolve("src/main/resources/application.properties")));
        progress.accept("Building the twin app (Maven, Spring Boot " + boot + ")");
        Path buildLog = dir.resolve("build.log");
        var build = tools.run(tools.maven(List.of("-B", "-DskipTests", "package")), dir, jdk, buildLog, tools.buildTimeout());
        result.put("build", Map.of("ok", build.ok(), "seconds", build.seconds(), "errors", BuildTools.errors(buildLog, 25)));
        if (!build.ok()) {
            String tail = BuildTools.tail(buildLog, 80);
            boolean resolution = tail.contains("Could not resolve") || tail.contains("Non-resolvable") || tail.contains("Could not find artifact");
            return new Outcome(resolution ? "INCONCLUSIVE" : "FAILED", resolution
                    ? "A dependency version could not be resolved from Maven Central."
                    : "The library combination does not build.", result, tail);
        }

        progress.accept("Starting the twin app");
        int port = TwinApp.freePort();
        Path runLog = dir.resolve("run.log");
        Process app = tools.start(List.of(tools.java(jdk).toString(), "-jar", "target/twin.jar", "--server.port=" + port,
                "--server.address=127.0.0.1"), dir, jdk, runLog);
        try {
            Instant deadline = Instant.now().plus(tools.startupTimeout());
            long started = System.nanoTime();
            boolean up = false;
            while (Instant.now().isBefore(deadline) && app.isAlive()) {
                String out = Files.exists(runLog) ? Files.readString(runLog, StandardCharsets.ISO_8859_1) : "";
                if (out.contains("Started TwinApplication")) {
                    up = true;
                    break;
                }
                Thread.sleep(1_000);
            }
            long seconds = (System.nanoTime() - started) / 1_000_000_000L;
            result.put("startup", Map.of("ok", up, "seconds", seconds, "errors", BuildTools.errors(runLog, 25)));
            if (!up) {
                return new Outcome(app.isAlive() ? "INCONCLUSIVE" : "FAILED", app.isAlive()
                        ? "The twin did not finish starting within " + tools.startupTimeout().toMinutes() + " minutes."
                        : "The twin app failed to start with this library combination and these settings.", result, BuildTools.tail(runLog, 80));
            }
            List<TwinApp.ProbeResult> probes = TwinApp.probe(port, spec.probes(), progress);
            result.put("probes", probes);
            boolean pass = probes.stream().allMatch(TwinApp.ProbeResult::pass);
            return new Outcome(pass ? "PASSED" : "FAILED", pass ? passSummary
                    : "The twin started, but " + probes.stream().filter(p -> !p.pass()).count() + " probe(s) did not get the expected response.",
                    result, BuildTools.tail(runLog, 40));
        } finally {
            BuildTools.kill(app);
            app.waitFor();
        }
    }
}
