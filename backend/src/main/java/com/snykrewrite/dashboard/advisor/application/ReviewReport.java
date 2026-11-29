package com.snykrewrite.dashboard.advisor.application;

import tools.jackson.databind.json.JsonMapper;

/**
 * Claude's answer split into the human report and the machine-readable decision block - the last fenced
 * {@code ```json} block. An invalid or missing block keeps the whole text as the report.
 *
 * @param decisions the JSON text, or null
 */
public record ReviewReport(String markdown, String decisions) {

    public static ReviewReport parse(String text, JsonMapper json) {
        String t = text == null ? "" : text.trim();
        int start = t.lastIndexOf("```json");
        if (start < 0) {
            return new ReviewReport(t, null);
        }
        int bodyStart = t.indexOf('\n', start);
        int end = bodyStart < 0 ? -1 : t.indexOf("```", bodyStart);
        if (end < 0) {
            return new ReviewReport(t, null);
        }
        String body = t.substring(bodyStart + 1, end).trim();
        try {
            if (!json.readTree(body).isObject()) {
                return new ReviewReport(t, null);
            }
            return new ReviewReport(t.substring(0, start).trim(), body);
        } catch (RuntimeException invalid) {
            return new ReviewReport(t, null);
        }
    }
}
