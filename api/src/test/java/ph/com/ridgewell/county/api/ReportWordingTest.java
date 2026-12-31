package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.PaymentRecords;

/**
 * Plan PI8, T3 (abuse case A15): a file or a statement is never passed off as a BIR invoice or
 * receipt (ADR 0019, ADR 0021 PD2). No header, no component of the statement's records and no
 * source of the report classes says invoice, receipt, official, TIN or VAT.
 */
class ReportWordingTest {
  private static final Path BASE = Path.of("src/main/java/ph/com/ridgewell/county");

  /** The words in any case, and TIN and VAT as the abbreviations they are. */
  private static final Pattern FORBIDDEN =
      Pattern.compile("(?i:invoice|receipt|official)|\\bTIN\\b|\\bVAT\\b");

  private static final List<String> SOURCES =
      List.of(
          "domain/Csv.java",
          "domain/Period.java",
          "domain/ReportRows.java",
          "persistence/Reports.java",
          "persistence/Statements.java",
          "api/Periods.java",
          "api/ReportCsv.java",
          "api/ReportViews.java",
          "api/OwnerReportResource.java");

  @Test
  void noHeaderOfTheFourFilesSaysInvoiceReceiptOfficialTinOrVat() {
    List<String> found = new ArrayList<>();
    for (var header :
        List.of(
            ReportCsv.ORDERS,
            ReportCsv.SALES_BY_RESELLER,
            ReportCsv.SALES_BY_PRODUCT,
            ReportCsv.SALES_BY_DATE))
      for (String name : header) if (FORBIDDEN.matcher(name).find()) found.add(name);
    assertEquals(List.of(), found);
  }

  @Test
  void noComponentOfTheStatementSaysInvoiceReceiptOfficialTinOrVat() {
    List<String> found = new ArrayList<>();
    for (Class<?> record :
        List.of(
            PaymentRecords.Statement.class,
            PaymentRecords.StatementOrder.class,
            PaymentViews.Statement.class,
            PaymentViews.StatementOrder.class))
      for (String name :
          Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).toList())
        if (FORBIDDEN.matcher(name).find()) found.add(record.getName() + "." + name);
    assertEquals(List.of(), found);
  }

  @Test
  void noSourceOfTheReportClassesSaysInvoiceReceiptOfficialTinOrVat() throws IOException {
    List<String> found = new ArrayList<>();
    for (String source : SOURCES) {
      Path file = BASE.resolve(source);
      assertTrue(Files.exists(file), source + " does not exist");
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (FORBIDDEN.matcher(lines.get(i)).find())
          found.add(source + ":" + (i + 1) + ": " + lines.get(i).strip());
    }
    assertEquals(List.of(), found);
  }
}
