package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** How a downloaded file writes its cells and records. */
public final class Csv {
  private Csv() {}

  public static String text(String value) {
    throw new UnsupportedOperationException();
  }

  public static String money(BigDecimal value) {
    throw new UnsupportedOperationException();
  }

  public static String quantity(BigDecimal value) {
    throw new UnsupportedOperationException();
  }

  public static String date(LocalDate value) {
    throw new UnsupportedOperationException();
  }

  public static String timestamp(Instant value, ZoneId zone) {
    throw new UnsupportedOperationException();
  }

  public static byte[] file(List<String> header, List<List<String>> rows) {
    throw new UnsupportedOperationException();
  }
}
