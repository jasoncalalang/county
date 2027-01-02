package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.SmsFixtures.CONNECTION;
import static ph.com.ridgewell.county.api.SmsFixtures.MESSAGE;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.SmsRules;

/** Connections and texts as stored: what the database refuses, whoever asks (PI19, C-M1, T3). */
@QuarkusTest
class SmsSchemaTest {
  private static final String THEN = "2026-12-31T02:00:00Z";

  @Inject AgroalDataSource source;

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static PaymentShop shop(Connection c, String table) throws SQLException {
    TestSql.requireTable(c, table);
    return PaymentShop.make(c, "sms-schema-" + UUID.randomUUID());
  }

  private static String ref() {
    return UUID.randomUUID().toString().substring(0, 22);
  }

  private static List<String> stored(Enum<?>[] values) {
    return java.util.Arrays.stream(values).map(v -> v.name().toLowerCase(Locale.ROOT)).toList();
  }

  @Test
  void aBusinessHasOneConnectionAtATimeAndOneThatEndedHasNoKey() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c, "sms_connection");
      String ref = ref();
      TestSql.execute(c, CONNECTION, s.tenant(), ref, "v1.none.none", null);
      refused(c, "sms_connection_current", CONNECTION, s.tenant(), ref(), "v1.none.none", null);
      refused(c, "sms_connection_ref_unique", CONNECTION, s.tenant(), ref, null, THEN);
      refused(c, "sms_connection_key_check", CONNECTION, s.tenant(), ref(), null, null);
      refused(c, "sms_connection_key_check", CONNECTION, s.tenant(), ref(), "v1.none.none", THEN);
      TestSql.execute(c, CONNECTION, s.tenant(), ref(), null, THEN);
      assertEquals(2, SmsFixtures.connections(c, s.tenant()).size());
    }
  }

  @Test
  void aTextIsOfAKindAndInAStateAndForAReasonThatCountyKnows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c, "sms_message");
      long rosa = s.rosa().id();
      long order = s.rosa().placed();
      for (String kind : stored(SmsRules.Kind.values()))
        for (String state : stored(SmsRules.State.values()))
          if (!state.equals("skipped"))
            TestSql.execute(c, MESSAGE, s.tenant(), rosa, order, kind, state, null);
      for (String reason : stored(SmsRules.Reason.values()))
        TestSql.execute(c, MESSAGE, s.tenant(), rosa, order, "confirmed", "skipped", reason);
      for (String kind : List.of("delivered", "CONFIRMED", ""))
        refused(
            c, "sms_message_kind_check", MESSAGE, s.tenant(), rosa, order, kind, "pending", null);
      for (String state : List.of("queued", "SENT", ""))
        refused(
            c, "sms_message_state_check", MESSAGE, s.tenant(), rosa, order, "confirmed", state,
            null);
      for (String reason : List.of("other", "LIMIT", ""))
        refused(
            c, "sms_message_reason_check", MESSAGE, s.tenant(), rosa, order, "confirmed",
            "skipped", reason);
    }
  }

  @Test
  void onlyATextThatWasNotSentHasAReason() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c, "sms_message");
      long rosa = s.rosa().id();
      long order = s.rosa().placed();
      refused(
          c, "sms_message_skipped_check", MESSAGE, s.tenant(), rosa, order, "confirmed", "skipped",
          null);
      refused(
          c, "sms_message_skipped_check", MESSAGE, s.tenant(), rosa, order, "confirmed", "sent",
          "limit");
    }
  }

  // T3: whatever the code does, a text of one business is of no order and no reseller of another.
  @Test
  void anOrderOfAnotherBusinessOrOfAnotherResellerIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c, "sms_message");
      var b = shop(c, "sms_message");
      String orders = "sms_message_tenant_id_reseller_id_order_id_fkey";
      for (long[] of :
          new long[][] {
            {b.tenant(), b.rosa().id(), a.rosa().placed()},
            {b.tenant(), a.rosa().id(), a.rosa().placed()},
            {b.tenant(), b.rosa().id(), b.ben().placed()}
          }) refused(c, orders, MESSAGE, of[0], of[1], of[2], "confirmed", "pending", null);
      assertEquals(List.of(), SmsFixtures.messages(c, b.tenant()));
    }
  }

  @Test
  void aResellerIsOffUntilSaidOtherwise() throws SQLException {
    try (Connection c = source.getConnection()) {
      var off =
          TestSql.one(
              c,
              "SELECT column_default AS d, is_nullable AS n FROM information_schema.columns WHERE"
                  + " table_schema = current_schema() AND table_name = 'reseller'"
                  + " AND column_name = 'sms'");
      assertEquals("false", off.get("d"));
      assertEquals("NO", off.get("n"));
    }
  }
}
