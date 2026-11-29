package com.snykrewrite.dashboard.compatibility.engine;

import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;

import java.util.List;

/**
 * Strategy: one independent question about an upgrade. Each implementation is a Spring bean; the engine runs all
 * of them, isolating failures so one broken step degrades confidence instead of aborting the analysis.
 */
public interface CompatibilityCheck {

    /** Short stable name shown in summaries ("jdk-level", "source-usage", ...). */
    String name();

    List<FindingDraft> evaluate(AnalysisContext context);
}
