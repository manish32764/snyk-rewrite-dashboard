package com.snykrewrite.dashboard.shared.web;

import java.util.List;

/** Stable paging envelope (Spring's Page JSON is not a public contract). */
public record PageResponse<T>(List<T> items, long total, int page, int size) {
}
