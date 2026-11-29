package com.snykrewrite.dashboard.ingestion.parsing;

import com.snykrewrite.dashboard.project.domain.ProjectSlug;

import java.util.Collection;
import java.util.Optional;

/**
 * Decides which project a finding belongs to when the row itself does not say. Precedence:
 * the project the user picked at upload &gt; a single project named inside the document &gt; the file name
 * convention {@code owner__repo_...}.
 */
public final class ProjectAttribution {

    private ProjectAttribution() {
    }

    public static Optional<String> defaultProject(ReportSource source, Collection<String> documentProjects) {
        if (source.projectHint() != null && !source.projectHint().isBlank()) {
            return Optional.of(source.projectHint().trim());
        }
        if (documentProjects.size() == 1) {
            return Optional.of(documentProjects.iterator().next());
        }
        return ProjectSlug.fromFileName(source.fileName()).map(ProjectSlug::value);
    }

    public static ReportParsingException unattributed(ReportSource source) {
        return new ReportParsingException(("'%s' does not say which repository it belongs to. Choose the project when "
                + "uploading, add a 'Repository' column, or name the file <owner>__<repo>_....").formatted(source.fileName()));
    }
}
