package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Delimited text. The delimiter (comma, semicolon, tab, pipe) is sniffed from the first line. */
@Component
@Order(100)
public class CsvReportParser extends TabularReportParser {

    private static final char[] CANDIDATE_DELIMITERS = {',', ';', '\t', '|'};

    @Override
    public ReportFormat format() {
        return ReportFormat.CSV;
    }

    @Override
    public boolean supports(ReportSource source) {
        if (source.isZipContainer()) {
            return false;
        }
        String prefix = source.textPrefix(4096);
        if (prefix.startsWith("{") || prefix.startsWith("[") || prefix.startsWith("<")) {
            return false;
        }
        String firstLine = prefix.lines().findFirst().orElse("");
        return sniffDelimiter(firstLine) != 0;
    }

    @Override
    protected List<TabularSheet> readSheets(ReportSource source) {
        String text = new String(source.content(), StandardCharsets.UTF_8).replace("﻿", "");
        char delimiter = sniffDelimiter(text.lines().findFirst().orElse(""));
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setDelimiter(delimiter)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .get();
        List<List<String>> rows = new ArrayList<>();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            for (CSVRecord record : parser) {
                rows.add(record.toList());
            }
        } catch (IOException | IllegalStateException e) {
            throw new ReportParsingException("Could not read delimited file '%s': %s"
                    .formatted(source.fileName(), e.getMessage()), e);
        }
        return List.of(new TabularSheet(source.fileName(), rows));
    }

    private static char sniffDelimiter(String line) {
        char best = 0;
        long bestCount = 0;
        for (char candidate : CANDIDATE_DELIMITERS) {
            long count = line.chars().filter(c -> c == candidate).count();
            if (count > bestCount) {
                best = candidate;
                bestCount = count;
            }
        }
        return bestCount >= 2 ? best : 0;
    }
}
