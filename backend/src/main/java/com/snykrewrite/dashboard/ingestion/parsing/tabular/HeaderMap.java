package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Maps canonical columns to physical column indexes for one sheet. */
public final class HeaderMap {

    private final Map<CanonicalColumn, Integer> indexes;
    private final int headerRow;

    private HeaderMap(Map<CanonicalColumn, Integer> indexes, int headerRow) {
        this.indexes = Collections.unmodifiableMap(indexes);
        this.headerRow = headerRow;
    }

    /** Tries each of the first {@code scanDepth} rows and keeps the one recognising the most columns. */
    public static Optional<HeaderMap> detect(List<List<String>> rows, int scanDepth, int minimumRecognised) {
        HeaderMap best = null;
        for (int r = 0; r < Math.min(scanDepth, rows.size()); r++) {
            HeaderMap candidate = fromRow(rows.get(r), r);
            if (best == null || candidate.indexes.size() > best.indexes.size()) {
                best = candidate;
            }
        }
        return best != null && best.indexes.size() >= minimumRecognised ? Optional.of(best) : Optional.empty();
    }

    static HeaderMap fromRow(List<String> row, int rowIndex) {
        Map<CanonicalColumn, Integer> found = new EnumMap<>(CanonicalColumn.class);
        Map<CanonicalColumn, Integer> foundRank = new EnumMap<>(CanonicalColumn.class);
        for (int c = 0; c < row.size(); c++) {
            String normalized = CanonicalColumn.normalizeHeader(row.get(c));
            if (normalized.isEmpty()) {
                continue;
            }
            for (CanonicalColumn column : CanonicalColumn.values()) {
                int rank = column.aliases().indexOf(normalized);
                if (rank >= 0 && rank < foundRank.getOrDefault(column, Integer.MAX_VALUE)) {
                    found.put(column, c);
                    foundRank.put(column, rank);
                }
            }
        }
        return new HeaderMap(found, rowIndex);
    }

    public boolean has(CanonicalColumn column) {
        return indexes.containsKey(column);
    }

    public int headerRow() {
        return headerRow;
    }

    public String value(List<String> row, CanonicalColumn column) {
        Integer i = indexes.get(column);
        if (i == null || i >= row.size()) {
            return null;
        }
        String v = row.get(i);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
