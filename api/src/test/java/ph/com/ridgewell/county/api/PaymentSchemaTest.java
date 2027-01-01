package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.PaymentFixtures.LINE;
import static ph.com.ridgewell.county.api.PaymentFixtures.PAYMENT;
import static ph.com.ridgewell.county.api.PaymentFixtures.VOID;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Payments as stored (plan PI16, A-M2): what the database refuses whoever asks. */
@QuarkusTest
class PaymentSchemaTest {
  private static final String DAY = "2026-12-30";

  @Inject AgroalDataSource source;

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    TestSql.requireTable(c, "payment");
    return PaymentShop.make(c, "payment-schema-" + UUID.randomUUID());
  }

  // T1
  @Test
  void aPaymentItsLinesAndItsVoidAreOfOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      long theirs = PaymentFixtures.payment(c, a.tenant(), a.rosa().id(), "100", DAY);
      long mine = PaymentFixtures.payment(c, b.tenant(), b.rosa().id(), "100", DAY);
      refused(
          c, "payment_tenant_id_reseller_id_fkey",
          PAYMENT, a.rosa().id(), "100", "cash", DAY, UUID.randomUUID(), b.tenant());
      refused(
          c, "payment_allocation_tenant_id_reseller_id_payment_id_fkey",
          LINE, b.rosa().id(), theirs, b.rosa().thousand(), "100", b.tenant());
      refused(
          c, "payment_allocation_tenant_id_reseller_id_order_id_fkey",
          LINE, b.rosa().id(), mine, a.rosa().thousand(), "100", b.tenant());
      refused(
          c, "payment_void_tenant_id_reseller_id_payment_id_fkey",
          VOID, theirs, b.rosa().id(), "Not mine", b.tenant());
    }
  }

  // T3
  @Test
  void aLineAndAVoidAreOfTheResellerWhoPaid() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long payment = PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "100", DAY);
      refused(
          c, "payment_allocation_tenant_id_reseller_id_order_id_fkey",
          LINE, s.rosa().id(), payment, s.ben().thousand(), "100", s.tenant());
      refused(
          c, "payment_allocation_tenant_id_reseller_id_payment_id_fkey",
          LINE, s.ben().id(), payment, s.ben().thousand(), "100", s.tenant());
      refused(
          c, "payment_void_tenant_id_reseller_id_payment_id_fkey",
          VOID, payment, s.ben().id(), "Not theirs", s.tenant());
      PaymentFixtures.line(c, s.tenant(), s.rosa().id(), payment, s.rosa().thousand(), "100");
      assertEquals(
          1, TestSql.execute(c, VOID, payment, s.rosa().id(), "Typed twice", s.tenant()));
    }
  }

  @Test
  void anAmountIsAboveNothingAndAMethodIsOneOfTheSix() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long rosa = s.rosa().id();
      for (String amount : List.of("0", "-1"))
        refused(
            c, "payment_amount_check",
            PAYMENT, rosa, amount, "cash", DAY, UUID.randomUUID(), s.tenant());
      for (String method : List.of("card", "GCASH", ""))
        refused(
            c, "payment_method_check",
            PAYMENT, rosa, "100", method, DAY, UUID.randomUUID(), s.tenant());
      for (String method :
          List.of("cash", "gcash", "maya", "bank_transfer", "cheque", "other"))
        assertEquals(
            1,
            TestSql.execute(
                c, PAYMENT, rosa, "100", method, DAY, UUID.randomUUID(), s.tenant()));
      long payment = PaymentFixtures.payment(c, s.tenant(), rosa, "100", DAY);
      refused(
          c, "payment_allocation_amount_check",
          LINE, rosa, payment, s.rosa().thousand(), "0", s.tenant());
    }
  }

  // T5
  @Test
  void aKeyIsOfOnePaymentOfABusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      UUID key = UUID.randomUUID();
      assertEquals(
          1, TestSql.execute(c, PAYMENT, a.rosa().id(), "100", "cash", DAY, key, a.tenant()));
      refused(
          c, "payment_key_unique",
          PAYMENT, a.ben().id(), "100", "cash", DAY, key, a.tenant());
      assertEquals(
          1, TestSql.execute(c, PAYMENT, b.rosa().id(), "100", "cash", DAY, key, b.tenant()));
    }
  }

  @Test
  void aPaymentIsVoidedOnceAndForAReason() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long rosa = s.rosa().id();
      long payment = PaymentFixtures.payment(c, s.tenant(), rosa, "100", DAY);
      for (String blank : List.of("", "  "))
        refused(c, "payment_void_reason_check", VOID, payment, rosa, blank, s.tenant());
      assertEquals(1, TestSql.execute(c, VOID, payment, rosa, "Typed twice", s.tenant()));
      refused(c, "payment_void_pkey", VOID, payment, rosa, "Again", s.tenant());
    }
  }

  // T8
  @Test
  void nothingChangesOrRemovesAPaymentALineOrAVoid() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long rosa = s.rosa().id();
      long payment = PaymentFixtures.payment(c, s.tenant(), rosa, "100", DAY);
      PaymentFixtures.line(c, s.tenant(), rosa, payment, s.rosa().thousand(), "100");
      TestSql.execute(c, VOID, payment, rosa, "Typed twice", s.tenant());
      for (String table : List.of("payment", "payment_allocation", "payment_void")) {
        refused(c, table + " is append-only", "UPDATE " + table + " SET at = now()");
        refused(c, table + " is append-only", "DELETE FROM " + table);
        refused(c, "is append-only", "TRUNCATE " + table + " CASCADE");
      }
    }
  }

  // What a reseller's row adds up (Receivables) would else read the lines of every business.
  @Test
  void theLinesOfAResellersPaymentsHaveAnIndex() throws SQLException {
    try (Connection c = source.getConnection()) {
      var definitions =
          TestSql.rows(
                  c,
                  "SELECT indexdef AS definition FROM pg_indexes WHERE schemaname ="
                      + " current_schema() AND tablename = 'payment_allocation'")
              .stream()
              .map(row -> (String) row.get("definition"))
              .toList();
      assertTrue(
          definitions.stream().anyMatch(d -> d.endsWith("(tenant_id, reseller_id)")),
          definitions.toString());
    }
  }

  // C-M1: a use of credit looks its key up before anything else, over every line there is.
  @Test
  void theKeyOfAUseOfCreditHasAnIndex() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          1,
          TestSql.rows(
                  c,
                  "SELECT 1 AS one FROM pg_indexes WHERE schemaname = current_schema() AND"
                      + " tablename = 'payment_allocation' AND indexdef LIKE"
                      + " '%(tenant_id, credit_key)'")
              .size());
    }
  }
}
