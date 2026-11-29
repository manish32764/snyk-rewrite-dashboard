package com.snykrewrite.dashboard.compatibility.workspace;

import java.nio.file.Path;
import java.util.List;

/** Public entry point to locating previously compiled first-party classes in a workspace. */
public final class CompiledClasses {

    private CompiledClasses() {
    }

    public static List<Path> in(Path workspace) {
        return WorkspaceFiles.compiledClassDirectories(workspace);
    }
}
