package com.snykrewrite.dashboard.ingestion.parsing;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Chain of responsibility over the registered {@link ReportParser} strategies. Parsers are ordered by
 * specificity (SARIF before generic JSON, binary formats before text) via {@code @Order}.
 */
@Component
public class ReportParserRegistry {

    private final List<ReportParser> parsers;

    public ReportParserRegistry(List<ReportParser> parsers) {
        this.parsers = List.copyOf(parsers);
    }

    public ReportParser parserFor(ReportSource source) {
        return parsers.stream()
                .filter(p -> p.supports(source))
                .findFirst()
                .orElseThrow(() -> new ReportParsingException(
                        "Unrecognised report format for '%s'. Supported: %s".formatted(source.fileName(),
                                supportedFormats())));
    }

    public String supportedFormats() {
        return parsers.stream().map(p -> p.format().name()).collect(Collectors.joining(", "));
    }
}
