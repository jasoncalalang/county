package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The PayMongo connections of a business as stored (plan PI17). */
final class OnlineFixtures {
  private OnlineFixtures() {}

  /** A connection with this hook; its sealed values are no secret and open under no key. */
  static final String CONNECTION =
      "INSERT INTO payment_connection(tenant_id,hook,live,key_sealed,webhook_sealed,"
          + "provider_webhook_id,connected_at,ended_at) VALUES (?,?,false,?,'v1.none.none',"
          + "'hook_fixture',now(),?::timestamptz)";

  /**
   * A session for an order of a reseller's, by these columns in turn: the business, the reseller, the
   * order, the connection, the request's key, the amount, the state, PayMongo's id and the payment.
   */
  static final String SESSION =
      "INSERT INTO payment_session(tenant_id,reseller_id,order_id,connection_id,request_key,"
          + "amount,state,provider_id,payment_id,created_at,called_at) VALUES"
          + " (?,?,?,?,?,?::numeric,?,?,?::bigint,now(),now())";

  /** A session for an order of Rosa's, of the connection the shop has; its id. */
  static long session(Connection c, PaymentShop s, long order, String amount, String state)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            SESSION + " RETURNING id",
            s.tenant(),
            s.rosa().id(),
            order,
            TestSql.id(connections(c, s.tenant()).getLast()),
            UUID.randomUUID(),
            amount,
            state,
            "cs_fixture_" + order,
            null));
  }

  /** The sessions of an order, oldest first, with every column. */
  static List<Map<String, Object>> sessions(Connection c, long order) throws SQLException {
    return TestSql.rows(c, "SELECT * FROM payment_session WHERE order_id = ? ORDER BY id", order);
  }

  /** The connections of a business, oldest first, with every column. */
  static List<Map<String, Object>> connections(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c, "SELECT * FROM payment_connection WHERE tenant_id = ? ORDER BY id", tenant);
  }

  /** The tables of the whole schema with a row that holds this text in any column. */
  static List<String> tablesHolding(Connection c, String text) throws SQLException {
    var tables =
        TestSql.rows(
            c,
            "SELECT table_name AS name FROM information_schema.tables WHERE table_schema ="
                + " current_schema() AND table_type = 'BASE TABLE' ORDER BY 1");
    List<String> holding = new ArrayList<>();
    for (var table : tables)
      if (!TestSql.rows(
              c,
              "SELECT 1 FROM " + table.get("name") + " t WHERE strpos(t::text, ?) > 0 LIMIT 1",
              text)
          .isEmpty()) holding.add((String) table.get("name"));
    return holding;
  }
}
