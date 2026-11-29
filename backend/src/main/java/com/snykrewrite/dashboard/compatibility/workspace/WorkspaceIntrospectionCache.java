package com.snykrewrite.dashboard.compatibility.workspace;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Per-workspace memo of the expensive, upgrade-independent facts: build descriptor, resolved classpath and source
 * index. A plan of 40 upgrades for one repository then runs Maven and indexes sources once, not 40 times.
 * Small LRU (source indexes hold file text) with a TTL so edits to the checkout are picked up.
 */
@Component
public class WorkspaceIntrospectionCache {

    private static final int MAX_WORKSPACES = 3;
    private static final Duration TTL = Duration.ofMinutes(30);

    private final BuildDescriptorReader buildReader;
    private final ClasspathResolution classpaths;
    private final SourceIndexer sourceIndexer;
    private final Clock clock;
    private final Map<Path, CachedWorkspace> entries = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, CachedWorkspace> eldest) {
            return size() > MAX_WORKSPACES;
        }
    };

    public WorkspaceIntrospectionCache(BuildDescriptorReader buildReader, ClasspathResolution classpaths,
                                       SourceIndexer sourceIndexer, Clock clock) {
        this.buildReader = buildReader;
        this.classpaths = classpaths;
        this.sourceIndexer = sourceIndexer;
        this.clock = clock;
    }

    /** Facts about one workspace; each computed on first use and shared by concurrent analyses. */
    public static final class Introspection {
        private final Memo<BuildDescriptor> build;
        private final Memo<ResolvedClasspath> classpath;
        private final Memo<SourceIndex> sources;

        private Introspection(Path root, BuildDescriptorReader reader, ClasspathResolution resolution, SourceIndexer indexer) {
            this.build = new Memo<>(() -> reader.read(root));
            this.classpath = new Memo<>(() -> resolution.resolve(root, build.get()));
            this.sources = new Memo<>(() -> indexer.index(root));
        }

        public BuildDescriptor build() {
            return build.get();
        }

        public ResolvedClasspath classpath() {
            return classpath.get();
        }

        public SourceIndex sources() {
            return sources.get();
        }
    }

    public synchronized Introspection of(Path workspace) {
        Path key = workspace.toAbsolutePath().normalize();
        CachedWorkspace entry = entries.get(key);
        Instant now = clock.instant();
        if (entry == null || entry.created().plus(TTL).isBefore(now)) {
            entry = new CachedWorkspace(new Introspection(key, buildReader, classpaths, sourceIndexer), now);
            entries.put(key, entry);
        }
        return entry.introspection();
    }

    private record CachedWorkspace(Introspection introspection, Instant created) {
    }

    /** Thread-safe compute-once; a second caller blocks until the first finishes, then shares the result. */
    private static final class Memo<T> {
        private final Supplier<T> supplier;
        private T value;
        private RuntimeException failure;
        private boolean done;

        Memo(Supplier<T> supplier) {
            this.supplier = supplier;
        }

        synchronized T get() {
            if (!done) {
                try {
                    value = supplier.get();
                } catch (RuntimeException e) {
                    failure = e;
                }
                done = true;
            }
            if (failure != null) {
                throw failure;
            }
            return value;
        }
    }
}
