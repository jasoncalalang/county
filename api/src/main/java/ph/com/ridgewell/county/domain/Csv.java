package ph.com.ridgewell.county.domain;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * How a downloaded file writes its cells and records (plan PI8): UTF-8 with a byte order mark,
 * commas, every record ending CRLF. Text is always quoted and guarded against formula injection;
 * figures and dates are written from typed values.
 */
public final class Csv {
  private Csv() {}

  private static final byte[] BYTE_ORDER_MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
  private static final String RECORD_END = "\r\n";
  private static final DateTimeFormatter WALL_TIME =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

  /** The characters a spreadsheet reads as the start of a formula, and their full-width forms. */
  private static final String FORMULA_STARTS = "=+-@\uFF1D\uFF0B\uFF0D\uFF20";

  /**
   * A text cell: in double quotes with {@code "} doubled, and a leading {@code '} when its first
   * character after leading white space would start a formula. One rule for every text cell.
   */
  public static String text(String value) {
    String guarded = startsAFormula(value) ? "'" + value : value;
    return "\"" + guarded.replace("\"", "\"\"") + "\"";
  }

  private static boolean startsAFormula(String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
      return FORMULA_STARTS.indexOf(c) >= 0;
    }
    return false;
  }

  /** Two places and a point, no separator, never an exponent: {@code 1234.50}. */
  public static String money(BigDecimal value) {
    return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
  }

  /** As the API writes a quantity: no trailing zeros, never an exponent. */
  public static String quantity(BigDecimal value) {
    return Quantity.wire(value).toPlainString();
  }

  public static String date(LocalDate value) {
    return value.toString();
  }

  /** The wall time in the zone, to the second: {@code 2026-12-23 14:05:09}. */
  public static String timestamp(Instant value, ZoneId zone) {
    return WALL_TIME.format(value.atZone(zone));
  }

  /** The whole file: the mark, the header's names as text cells, then each row's written cells. */
  public static byte[] file(List<String> header, List<List<String>> rows) {
    var out = new ByteArrayOutputStream();
    out.writeBytes(BYTE_ORDER_MARK);
    out.writeBytes(record(header.stream().map(Csv::text).toList()));
    for (List<String> row : rows) out.writeBytes(record(row));
    return out.toByteArray();
  }

  private static byte[] record(List<String> cells) {
    return (String.join(",", cells) + RECORD_END).getBytes(StandardCharsets.UTF_8);
  }
}
