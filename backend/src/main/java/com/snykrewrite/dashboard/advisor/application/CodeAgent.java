package com.snykrewrite.dashboard.advisor.application;

import java.nio.file.Path;

/**
 * Port: an AI coding agent that can read a repository and answer one prompt about it, read-only.
 * Implemented by the local Claude Code CLI; replaceable (other CLIs, the API) without touching the use case.
 */
public interface CodeAgent {

    /**
     * @param installed  the agent's executable was found
     * @param signedIn   it can call its model (signed in, or an API key is configured)
     * @param setupHint  what the user has to do when it is not ready, else null
     */
    record Status(boolean installed, String executable, String version, boolean signedIn, String authMethod,
                  String setupHint) {

        public boolean ready() {
            return installed && signedIn;
        }
    }

    /**
     * @param error    the agent reported a failure (text then explains it)
     * @param text     the agent's final answer
     * @param model    model(s) that answered, when reported
     */
    record Run(boolean error, String text, Double costUsd, Long durationMs, Integer turns, String model) {
    }

    Status status();

    /**
     * @param allowEdits may create and edit files inside the working directory only (used on disposable copies)
     * @param maxTurns   turn cap for this run (token guard-rail); 0 = the configured default
     */
    record Options(boolean allowEdits, int maxTurns) {
        public static final Options READ_ONLY = new Options(false, 0);
    }

    /** Runs one prompt read-only with the repository as working directory. Blocks; may take many minutes. */
    default Run run(Path workspace, String prompt) {
        return run(workspace, prompt, Options.READ_ONLY);
    }

    Run run(Path workspace, String prompt, Options options);
}
