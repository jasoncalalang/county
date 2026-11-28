package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Requests shared by the tests that run the application at a pinned time. */
final class ClockFixtures {
  private static final String JSON = "application/json";

  private ClockFixtures() {}

  /** An order of 10 of the shop's pack by its first reseller, with extra top-level JSON fields. */
  static String placeBody(DiscrepancyFixtures.Shop s, String extraFields) {
    return "{\"lines\":[{\"productId\":"
        + s.ham()
        + ",\"quantity\":10}],\"idempotencyKey\":\""
        + UUID.randomUUID()
        + "\""
        + extraFields
        + "}";
  }

  static RequestSpecification json() {
    return given().basePath("").contentType(JSON);
  }

  static JsonPath place(DiscrepancyFixtures.Shop s) {
    return place(s, "");
  }

  static JsonPath place(DiscrepancyFixtures.Shop s, String extraFields) {
    return json()
        .body(placeBody(s, extraFields))
        .post("/api/order/" + s.rosaToken() + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath();
  }

  static JsonPath catalog(DiscrepancyFixtures.Shop s) {
    return given()
        .basePath("")
        .get("/api/order/" + s.rosaToken())
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  /**
   * A quote for 10 packs, written as stored, valid through {@code expiresOn}. A sent quote has a
   * sent time; a draft has none.
   */
  static long quote(
      Connection c, DiscrepancyFixtures.Shop s, int number, String status, String expiresOn)
      throws SQLException {
    long id =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,"
                    + "delivery_date,status,total,sent_at) VALUES (?,?,?,'2026-11-01T00:00:00Z',"
                    + "?::date,'2026-11-02',?,1200,"
                    + "CASE WHEN ? = 'sent' THEN '2026-11-01T00:00:00Z'::timestamptz END)"
                    + " RETURNING id",
                s.tenant(),
                s.rosa(),
                number,
                expiresOn,
                status,
                status));
    TestSql.execute(
        c,
        "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,"
            + "price,total) VALUES (?,?,?,'Hamonado','pack',10,120,1200)",
        s.tenant(),
        id,
        s.ham());
    return id;
  }
}
