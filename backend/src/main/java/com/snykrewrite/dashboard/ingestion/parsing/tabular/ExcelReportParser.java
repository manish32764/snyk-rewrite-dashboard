package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads .xlsx with POI's streaming (SAX) API: memory stays proportional to cell text, not to POI's object model,
 * so a 30,000-row portfolio workbook parses in a few hundred milliseconds. Cached formula results are used.
 */
@Component
@Order(30)
public class ExcelReportParser extends TabularReportParser {

    private static final int MAX_ROWS_PER_SHEET = 1_000_000;

    @Override
    public ReportFormat format() {
        return ReportFormat.EXCEL;
    }

    @Override
    public boolean supports(ReportSource source) {
        return source.isZipContainer() && !source.hasExtension(".docx", ".pptx", ".jar", ".zip");
    }

    @Override
    protected List<TabularSheet> readSheets(ReportSource source) {
        List<TabularSheet> sheets = new ArrayList<>();
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(source.content()))) {
            XSSFReader reader = new XSSFReader(pkg);
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            StylesTable styles = reader.getStylesTable();
            XSSFReader.SheetIterator iterator = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (iterator.hasNext()) {
                try (InputStream sheetStream = iterator.next()) {
                    GridCollector grid = new GridCollector();
                    XMLReader xml = XMLHelper.newXMLReader();
                    xml.setContentHandler(new XSSFSheetXMLHandler(styles, null, strings, grid, new DataFormatter(), false));
                    xml.parse(new InputSource(sheetStream));
                    sheets.add(new TabularSheet(iterator.getSheetName(), grid.rows));
                }
            }
        } catch (ReportParsingException e) {
            throw e;
        } catch (Exception e) {
            throw new ReportParsingException("Could not read Excel workbook '%s': %s"
                    .formatted(source.fileName(), e.getMessage()), e);
        }
        return sheets;
    }

    /** Collects SAX cell events into a dense row/column grid. */
    private static final class GridCollector implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final List<List<String>> rows = new ArrayList<>();
        private List<String> current;
        private int nextColumn;

        @Override
        public void startRow(int rowNum) {
            if (rows.size() >= MAX_ROWS_PER_SHEET) {
                throw new ReportParsingException("Sheet exceeds " + MAX_ROWS_PER_SHEET + " rows");
            }
            while (rows.size() < rowNum) {
                rows.add(List.of()); // keep row indexes aligned with the sheet
            }
            current = new ArrayList<>();
            nextColumn = 0;
        }

        @Override
        public void endRow(int rowNum) {
            rows.add(current);
        }

        @Override
        public void cell(String cellReference, String formattedValue, XSSFComment comment) {
            int column = cellReference == null ? nextColumn : new CellReference(cellReference).getCol();
            while (current.size() < column) {
                current.add(null);
            }
            current.add(formattedValue);
            nextColumn = column + 1;
        }
    }
}
