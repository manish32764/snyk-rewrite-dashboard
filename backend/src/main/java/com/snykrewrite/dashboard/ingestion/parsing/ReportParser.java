package com.snykrewrite.dashboard.ingestion.parsing;

/**
 * Strategy for one input format. Implementations are stateless Spring beans; adding a format means adding a
 * bean - nothing else changes (Open/Closed). {@link ReportParserRegistry} chooses among them.
 */
public interface ReportParser {

    ReportFormat format();

    /** Cheap sniffing (magic bytes, first characters, extension). Must not fully parse. */
    boolean supports(ReportSource source);

    /** @throws ReportParsingException when the content is recognised but unusable */
    ParsedReport parse(ReportSource source);
}
