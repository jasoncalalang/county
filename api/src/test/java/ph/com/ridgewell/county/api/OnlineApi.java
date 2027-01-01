package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/**
 * The requests of an owner's PayMongo account, as the signed-in caller, and those of a reseller who
 * pays with their link (plan PI17).
 */
final class OnlineApi {
  private OnlineApi() {}

  /** Where the connection is, as {@link AccessTable} writes a path. */
  static final String PATH = "settings/online-payments";

  /** A test key whose text ends in this letter repeated: built, so that none looks like a real one. */
  static String testKey(char letter) {
    return "sk_test_" + String.valueOf(letter).repeat(24);
  }

  /** The same, of the kind that moves money. */
  static String liveKey(char letter) {
    return "sk_live_" + String.valueOf(letter).repeat(24);
  }

  static String body(String key) {
    return "{\"secretKey\":\"" + key + "\"}";
  }

  static Response status() {
    return given().basePath("").get("/api/" + PATH);
  }

  static Response connect(String key) {
    return send(body(key));
  }

  static Response disconnect() {
    return given().basePath("").delete("/api/" + PATH);
  }

  static Response send(String body) {
    return given().basePath("").contentType("application/json").body(body).put("/api/" + PATH);
  }

  /** Where the online payment of an order is, for a reseller's link. */
  static String link(String token, long order) {
    return "/api/order/" + token + "/orders/" + order + "/online-payment";
  }

  /** What a link says can be paid online of an order. */
  static Response offer(String token, long order) {
    return given().basePath("").get(link(token, order));
  }

  /** The press on Pay for an order. */
  static Response pay(String token, long order) {
    return given().basePath("").post(link(token, order));
  }

  /** Has the link of a reseller ask PayMongo for the payment of an order. */
  static Response check(String token, long order) {
    return given().basePath("").post(link(token, order) + "/check");
  }

  /** The same, by the business of the order. */
  static Response checkAsMember(long order) {
    return given().basePath("").post("/api/orders/" + order + "/online-payment/check");
  }

  /** Where Pay sends the payer; it must send them somewhere. */
  static String paidAt(String token, long order) {
    return pay(token, order).then().statusCode(200).extract().path("checkoutUrl");
  }

  /** The whole of that answer when the order is offered: for so much, in this mode. */
  static String offered(String amount, boolean test, boolean waiting) {
    return "{\"offered\":true,\"amount\":"
        + amount
        + ",\"test\":"
        + test
        + ",\"waiting\":"
        + waiting
        + "}";
  }

  /** The same, when the order is not offered. */
  static String notOffered(boolean waiting) {
    return "{\"offered\":false,\"amount\":null,\"test\":false,\"waiting\":" + waiting + "}";
  }
}
