package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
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
}
