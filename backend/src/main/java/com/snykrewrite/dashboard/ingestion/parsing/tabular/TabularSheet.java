package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import java.util.List;

/** Format-neutral grid of cell text (null for empty cells). Produced by Excel and CSV readers alike. */
public record TabularSheet(String name, List<List<String>> rows) {
}
