package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of the branch tests, as the signed-in caller. */
final class BranchApi {
  private BranchApi() {}

  static Response list() {
    return given().basePath("").get("/api/branches");
  }
}
