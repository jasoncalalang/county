package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.NotificationFixtures.NOTIFICATION;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.NotificationRules;

/** Notifications as stored: what the database refuses, whoever asks (plan PI19, A-S1, T3). */
@QuarkusTest
class NotificationSchemaTest {
  @Inject AgroalDataSource source;

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    TestSql.requireTable(c, "notification");
    return PaymentShop.make(c, "notification-schema-" + UUID.randomUUID());
  }

  /** Which of the two ids each kind has: an order, a quote, or both. */
  private static Map<String, List<Boolean>> ids() {
    Map<String, List<Boolean>> ids = new LinkedHashMap<>();
    ids.put("order_placed", List.of(true, false));
    ids.put("order_cancelled", List.of(true, false));
    ids.put("quote_accepted", List.of(true, true));
    ids.put("quote_declined", List.of(false, true));
    ids.put("discrepancy_reported", List.of(true, false));
    ids.put("paid_online", List.of(true, false));
    return ids;
  }

  @Test
  void eachKindHasTheOrderOrTheQuoteItIsOfAndNoOther() throws SQLException {
    assertEquals(NotificationRules.Kind.values().length, ids().size());
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long rosa = s.rosa().id();
      long order = s.rosa().placed();
      long quote = NotificationFixtures.sentQuote(c, s, rosa, 1);
      for (var kind : ids().entrySet())
        for (boolean ofOrder : List.of(true, false))
          for (boolean ofQuote : List.of(true, false)) {
            Object[] row = {
              rosa, kind.getKey(), ofOrder ? order : null, ofQuote ? quote : null, s.tenant()
            };
            if (kind.getValue().equals(List.of(ofOrder, ofQuote)))
              assertEquals(1, TestSql.execute(c, NOTIFICATION, row), kind.getKey());
            else refused(c, "notification_subject_check", NOTIFICATION, row);
          }
      assertEquals(ids().size(), NotificationFixtures.rows(c, s.tenant()).size());
    }
  }

  @Test
  void aKindThatCountyDoesNotKnowIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      for (String kind : List.of("order_delivered", "ORDER_PLACED", ""))
        refused(
            c, "notification_kind_check", NOTIFICATION, s.rosa().id(), kind, s.rosa().placed(),
            null, s.tenant());
    }
  }

  // T3: whatever the code does, a row of one business leads to nothing of another.
  @Test
  void anOrderOrAQuoteOfAnotherBusinessOrOfAnotherResellerIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      long theirQuote = NotificationFixtures.sentQuote(c, a, a.rosa().id(), 1);
      String orders = "notification_tenant_id_reseller_id_order_id_fkey";
      refused(
          c, orders, NOTIFICATION, b.rosa().id(), "order_placed", a.rosa().placed(), null,
          b.tenant());
      refused(
          c, orders, NOTIFICATION, a.rosa().id(), "order_placed", a.rosa().placed(), null,
          b.tenant());
      refused(
          c, orders, NOTIFICATION, b.rosa().id(), "order_placed", b.ben().placed(), null,
          b.tenant());
      refused(
          c, "notification_tenant_id_quote_id_fkey", NOTIFICATION, b.rosa().id(),
          "quote_declined", null, theirQuote, b.tenant());
      assertEquals(List.of(), NotificationFixtures.rows(c, b.tenant()));
    }
  }

  @Test
  void aMemberHasOneMarkInABusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      String mark = "INSERT INTO notification_read(tenant_id,user_id,read_to) VALUES (?,?,?)";
      TestSql.execute(c, mark, s.tenant(), s.owner(c), 5);
      refused(c, "notification_read_pkey", mark, s.tenant(), s.owner(c), 6);
    }
  }
}
