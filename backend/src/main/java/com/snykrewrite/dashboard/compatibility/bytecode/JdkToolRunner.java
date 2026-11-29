package com.snykrewrite.dashboard.compatibility.bytecode;

import com.snykrewrite.dashboard.config.DashboardProperties;
import org.springframework.stereotype.Component;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.spi.ToolProvider;

/**
 * Runs JDK tools ({@code javap}, {@code jdeps}) in-process through {@link ToolProvider}: no shell, no command-line
 * length limits on Windows, no dependence on PATH. Requires the application to run on a full JDK.
 */
@Component
public class JdkToolRunner {

    private final Duration timeout;

    public JdkToolRunner(DashboardProperties properties) {
        this.timeout = properties.compatibility().toolTimeout();
    }

    public record ToolResult(int exitCode, String out, String err) {
        public boolean ok() {
            return exitCode == 0;
        }
    }

    public ToolResult run(String tool, List<String> args) {
        ToolProvider provider = ToolProvider.findFirst(tool)
                .orElseThrow(() -> new IllegalStateException(tool + " is not available: run the service on a JDK, not a JRE"));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CompletableFuture<Integer> run = CompletableFuture.supplyAsync(() -> {
            try (PrintWriter o = new PrintWriter(out); PrintWriter e = new PrintWriter(err)) {
                return provider.run(o, e, args.toArray(String[]::new));
            }
        });
        try {
            int code = run.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new ToolResult(code, out.toString(), err.toString());
        } catch (TimeoutException e) {
            run.cancel(true);
            throw new IllegalStateException(tool + " timed out after " + timeout, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(tool + " was interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(tool + " failed: " + e.getCause().getMessage(), e.getCause());
        }
    }
}
