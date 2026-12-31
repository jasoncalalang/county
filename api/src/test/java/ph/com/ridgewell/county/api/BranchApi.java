package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of the branch tests, as the signed-in caller. */
final class BranchApi {
  private BranchApi() {}

  private static Response sent(String method, String path, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .request(method, "/api/" + path);
  }

  static Response add(String name) {
    return sent("POST", "branches", "{\"name\":\"" + name + "\"}");
  }

  static Response list() {
    return given().basePath("").get("/api/branches");
  }
}
