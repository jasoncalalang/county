package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;

/**
 * A business that Rosa and Ben buy from, each with three delivered orders, of 1,000.00, 500.00 and
 * 300.00, and a placed one of 200.00. Rosa's are numbered 1 to 4 and Ben's 5 to 8, and nothing is
 * paid. Its tests are held on 31 December 2026.
 */
record PaymentShop(long tenant, long ham, Buyer rosa, Buyer ben) {
  static final String TODAY = "2026-12-31";

  /** A reseller with their orders, each named by what it comes to. */
  record Buyer(long id, String token, long thousand, long fiveHundred, long threeHundred, long placed) {}

  static PaymentShop make(Connection c, String subject) throws SQLException {
    long tenant = TestOwners.createBusiness(c, subject);
    long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "100");
    return new PaymentShop(
        tenant,
        ham,
        buyer(c, tenant, ham, "Rosa", "+639171234567", 1),
        buyer(c, tenant, ham, "Ben", "+639171234568", 5));
  }

  private static Buyer buyer(
      Connection c, long tenant, long ham, String name, String mobile, long number)
      throws SQLException {
    long id = ReportFixtures.reseller(c, tenant, name, mobile);
    return new Buyer(
        id,
        ReportFixtures.token(c, id),
        order(c, tenant, ham, id, number, "delivered", "2026-12-28", "10"),
        order(c, tenant, ham, id, number + 1, "delivered", "2026-12-29", "5"),
        order(c, tenant, ham, id, number + 2, "delivered", "2026-12-30", "3"),
        order(c, tenant, ham, id, number + 3, "placed", "2027-01-02", "2"));
  }

  /** An order of so many packs at 100.00 of a reseller's, as stored; its id. */
  static long order(
      Connection c,
      long tenant,
      long ham,
      long reseller,
      long number,
      String status,
      String delivery,
      String packs)
      throws SQLException {
    return ReportFixtures.order(
        c,
        tenant,
        reseller,
        number,
        status,
        LocalDate.parse(delivery),
        Instant.parse("2026-12-20T01:00:00Z"),
        false,
        "",
        new ReportFixtures.Line(ham, "Hamonado", "pack", packs, "100"));
  }

  /** The user who owns the business. */
  long owner(Connection c) throws SQLException {
    return ((Number)
            TestSql.one(c, "SELECT owner_user_id AS u FROM business WHERE id = ?", tenant)
                .get("u"))
        .longValue();
  }
}
