package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The operations the committed contract serves outside a reseller's link, for walks over all of them. */
final class ContractOperations {
  private ContractOperations() {}

  record Operation(String verb, String path) {
    /** The row of {@link AccessTable} this operation is. */
    String key() {
      return AccessTable.keyOf(verb, path);
    }

    /** The path with every placeholder replaced by {@code id}. */
    String urlWith(String id) {
      return path.replaceAll("\\{[^}]+}", id);
    }
  }

  /**
   * Those for whoever is signed in: all but the one that PayMongo calls, which a signature opens
   * (plan PI17, 3.8).
   */
  static List<Operation> ofPeople() {
    return all().stream().filter(o -> !o.key().equals(AccessTable.WEBHOOK)).toList();
  }

  @SuppressWarnings("unchecked")
  static List<Operation> all() {
    Map<String, Map<String, Object>> paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    List<Operation> operations = new ArrayList<>();
    for (var path : paths.entrySet()) {
      if (path.getKey().startsWith("/api/order/{token}")) continue;
      for (String verb : List.of("get", "post", "put", "patch", "delete"))
        if (path.getValue().containsKey(verb))
          operations.add(new Operation(verb, path.getKey()));
    }
    return operations;
  }
}
