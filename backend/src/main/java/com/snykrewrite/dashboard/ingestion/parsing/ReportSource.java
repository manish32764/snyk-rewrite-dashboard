package com.snykrewrite.dashboard.ingestion.parsing;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * An uploaded file plus what the user told us about it. Immutable; parsers only read it.
 *
 * @param projectHint optional project the user selected; used when the file itself does not name one
 */
public record ReportSource(String fileName, String contentType, byte[] content, String projectHint) {

    private static final byte[] ZIP_MAGIC = {'P', 'K', 3, 4};

    public ReportSource {
        Objects.requireNonNull(content, "content");
        fileName = fileName == null ? "upload" : fileName;
    }

    public boolean isZipContainer() {
        return content.length >= 4 && Arrays.equals(Arrays.copyOf(content, 4), ZIP_MAGIC);
    }

    /** First {@code n} characters decoded as UTF-8 with a BOM and leading whitespace removed. */
    public String textPrefix(int n) {
        String text = new String(content, 0, Math.min(n, content.length), StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        return text.stripLeading();
    }

    public boolean hasExtension(String... extensions) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        return Arrays.stream(extensions).anyMatch(lower::endsWith);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ReportSource other && fileName.equals(other.fileName)
                && Arrays.equals(content, other.content);
    }

    @Override
    public int hashCode() {
        return 31 * fileName.hashCode() + Arrays.hashCode(content);
    }

    @Override
    public String toString() {
        return "ReportSource[" + fileName + ", " + content.length + " bytes]";
    }
}
