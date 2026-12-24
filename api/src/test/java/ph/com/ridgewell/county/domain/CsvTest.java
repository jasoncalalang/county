package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Plan PI8, D1 to D4: the cells and records of a downloaded file. */
class CsvTest {
  @Test
  void aTextCellIsQuotedWithItsQuotesDoubledAndKeepsSeparatorsAndLineBreaksInside() {
    assertEquals("\"Rosa\"", Csv.text("Rosa"));
    assertEquals("\"\"", Csv.text(""));
    assertEquals("\"Aling \"\"Rosa\"\"\"", Csv.text("Aling \"Rosa\""));
    assertEquals("\"a,b\"", Csv.text("a,b"));
    assertEquals("\"a\tb\"", Csv.text("a\tb"));
    assertEquals("\"a\rb\"", Csv.text("a\rb"));
    assertEquals("\"a\nb\"", Csv.text("a\nb"));
    assertEquals("\"a\r\nb\"", Csv.text("a\r\nb"));
  }

  @Test
  void aTextCellThatASpreadsheetWouldEvaluateStartsWithAnApostrophe() {
    for (String formula :
        List.of(
            "=1+1",
            "+cmd",
            "-2+3",
            "@SUM(1+1)",
            "\uFF1D1+1",
            "\uFF0Bcmd",
            "\uFF0D2",
            "\uFF20SUM(1)",
            " =1+1",
            "\t=1+1",
            "\r=1+1",
            "\n=1+1",
            " \t\r\n@x"))
      assertEquals("\"'" + formula + "\"", Csv.text(formula), formula);
    assertEquals(
        "\"'=HYPERLINK(\"\"http://evil.test\"\",\"\"x\"\")\"",
        Csv.text("=HYPERLINK(\"http://evil.test\",\"x\")"));
  }

  @Test
  void aTextCellThatStartsWithAnythingElseIsLeftAsItIs() {
    for (String plain : List.of("Aling =Rosa", "a-b", "0917 123 4567", "", "Rosa@home", "1+1"))
      assertEquals("\"" + plain + "\"", Csv.text(plain), plain);
  }

  @Test
  void moneyHasTwoPlacesAndAPointAndNoExponent() {
    assertEquals("1234.50", Csv.money(new BigDecimal("1234.5")));
    assertEquals("1234.50", Csv.money(new BigDecimal("1234.50")));
    assertEquals("0.00", Csv.money(BigDecimal.ZERO));
    assertEquals("9999999999.99", Csv.money(new BigDecimal("9999999999.99")));
    assertEquals("1000.00", Csv.money(new BigDecimal("1E+3")));
  }

  @Test
  void aQuantityIsWrittenAsTheApiWritesItWithNoExponent() {
    assertEquals("10", Csv.quantity(new BigDecimal("10.000")));
    assertEquals("1.5", Csv.quantity(new BigDecimal("1.500")));
    assertEquals("0.333", Csv.quantity(new BigDecimal("0.333")));
    assertEquals("1000", Csv.quantity(new BigDecimal("1E+3")));
  }

  @Test
  void datesAreIsoAndPlacedAtIsTheWallTimeOfTheZone() {
    assertEquals("2026-12-23", Csv.date(java.time.LocalDate.of(2026, 12, 23)));
    assertEquals(
        "2026-12-24 00:30:00",
        Csv.timestamp(
            java.time.Instant.parse("2026-12-23T16:30:00Z"), java.time.ZoneId.of("Asia/Manila")));
    assertEquals(
        "2026-12-23 14:05:09",
        Csv.timestamp(
            java.time.Instant.parse("2026-12-23T06:05:09.123456Z"),
            java.time.ZoneId.of("Asia/Manila")));
  }

  private static final byte[] MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

  @Test
  void aFileStartsWithTheByteOrderMarkPutsTheHeaderFirstAndEndsEveryRecordCrlf() {
    byte[] file =
        Csv.file(
            List.of("Reseller", "Sales"),
            List.of(List.of(Csv.text("Rosa"), "10.00"), List.of(Csv.text("Ñora"), "2.50")));
    assertArrayEquals(MARK, Arrays.copyOf(file, 3));
    assertEquals(
        "\"Reseller\",\"Sales\"\r\n\"Rosa\",10.00\r\n\"Ñora\",2.50\r\n",
        new String(file, 3, file.length - 3, StandardCharsets.UTF_8));
    byte[] n = "Ñ".getBytes(StandardCharsets.UTF_8);
    assertTrue(indexOf(file, n) > 0, "Ñ is written as UTF-8");
  }

  @Test
  void aFileWithNoRowsIsTheHeaderAlone() {
    byte[] file = Csv.file(List.of("Delivery date", "Orders"), List.of());
    assertEquals(
        "\uFEFF\"Delivery date\",\"Orders\"\r\n", new String(file, StandardCharsets.UTF_8));
  }

  private static int indexOf(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i + needle.length <= haystack.length; i++) {
      for (int j = 0; j < needle.length; j++) if (haystack[i + j] != needle[j]) continue outer;
      return i;
    }
    return -1;
  }
}
