package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Money;

/**
 * Products, resellers and orders written as stored, with the numbers, times, statuses and lines a
 * report test chooses (plan PI8). An order's total is the sum of its rounded lines (ADR 0017).
 */
final class ReportFixtures {
  private ReportFixtures() {}

  /** A line of an order: the product, and the name, unit and price copied at placement. */
  record Line(long product, String name, String unit, String quantity, String price) {
    BigDecimal total() {
      return Money.line(new BigDecimal(price), new BigDecimal(quantity));
    }
  }

  static long product(Connection c, long tenant, String name, String unit, String price)
      throws SQLException {
    return CatalogFixtures.product(c, tenant, name, unit, price);
  }

  static long reseller(Connection c, long tenant, String name, String mobile) throws SQLException {
    String token = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    var at = TestSql.atBranch(c, TestSql.firstBranch(tenant));
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO reseller("
                + at.column()
                + "tenant_id,name,mobile,token) VALUES ("
                + at.value()
                + "?,?,?,?) RETURNING id",
            tenant,
            name,
            mobile,
            token));
  }

  /** The token of a reseller, to show that no file carries it. */
  static String token(Connection c, long reseller) throws SQLException {
    return TestSql.one(c, "SELECT token FROM reseller WHERE id = ?", reseller).get("token").toString();
  }

  /** An order as stored, numbered {@code number}, with its lines in the order given. */
  static long order(
      Connection c,
      long tenant,
      long reseller,
      long number,
      String status,
      LocalDate delivery,
      Instant placedAt,
      boolean paid,
      String note,
      Line... lines)
      throws SQLException {
    BigDecimal total = BigDecimal.ZERO;
    for (Line line : lines) total = total.add(line.total());
    var at = TestSql.atBranch(c, TestSql.firstBranch(tenant));
    long id =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO sales_order("
                    + at.column()
                    + "tenant_id,reseller_id,number,placed_at,delivery_date,status,total,note,"
                    + "paid,idempotency_key) VALUES ("
                    + at.value()
                    + "?,?,?,?,?,?,?,?,?,?) RETURNING id",
                tenant,
                reseller,
                number,
                Timestamp.from(placedAt),
                delivery,
                status,
                total,
                note,
                paid,
                UUID.randomUUID()));
    for (Line line : lines)
      CatalogFixtures.orderLine(
          c,
          tenant,
          id,
          new CatalogFixtures.Item(line.product(), line.name(), line.unit()),
          line.quantity(),
          line.price(),
          line.total().toPlainString());
    TestSql.execute(
        c,
        "UPDATE business SET next_order_number = greatest(next_order_number, ?) WHERE id = ?",
        number + 1,
        tenant);
    return id;
  }

  private static final byte[] MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

  /** The file after its byte order mark, which it must start with. */
  static String text(byte[] file) {
    if (file.length < 3 || file[0] != MARK[0] || file[1] != MARK[1] || file[2] != MARK[2])
      throw new AssertionError("The file does not start with the byte order mark");
    return new String(file, 3, file.length - 3, StandardCharsets.UTF_8);
  }

  /**
   * The records of a file's text, each without its CRLF: a CRLF inside double quotes is part of a
   * cell. Every record, the last included, must end CRLF.
   */
  static List<String> records(String text) {
    List<String> records = new ArrayList<>();
    boolean quoted = false;
    int start = 0;
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '"') quoted = !quoted;
      else if (!quoted && ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
        records.add(text.substring(start, i));
        start = i + 2;
        i++;
      }
    }
    if (start != text.length()) throw new AssertionError("The last record does not end CRLF");
    return records;
  }
}
