package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** A quote's lines name what is offered (plan PI9). */
class SellingUnitQuoteApiTest {
  static Response create(long reseller, String... lines) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + reseller
                + ",\"lines\":["
                + String.join(",", lines)
                + "],\"note\":\"\",\"expiresOn\":\"2099-01-01\"}")
        .post("/api/quotes");
  }
}
