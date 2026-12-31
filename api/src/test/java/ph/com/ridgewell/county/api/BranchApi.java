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

  static Response edit(long branch, String body) {
    return sent("PUT", "branches/" + branch, body);
  }

  /** What an edit sends: {@code days} such as {@code [6,7]}. */
  static String edited(String name, String cutoff, String days) {
    return "{\"name\":\"" + name + "\",\"cutoff\":\"" + cutoff + "\",\"deliveryDays\":" + days + "}";
  }

  static Response close(long branch) {
    return sent("POST", "branches/" + branch + "/close", "");
  }

  /** Puts a reseller at a branch, given as JSON. */
  static Response move(long reseller, Object branch) {
    return sent("PUT", "resellers/" + reseller + "/branch", "{\"branchId\":" + branch + "}");
  }

  static Response list() {
    return given().basePath("").get("/api/branches");
  }
}
