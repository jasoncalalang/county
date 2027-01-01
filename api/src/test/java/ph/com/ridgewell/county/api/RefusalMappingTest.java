package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import jakarta.ws.rs.core.Response;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * The exception mapper answers a domain refusal with the same Problem Details body that a {@link
 * Problem} thrown in a service used to write: status and title from the kind, the refusal's own
 * detail and field errors.
 */
class RefusalMappingTest {
  private final Problems problems = new Problems();

  private static Map<?, ?> body(Response response) {
    return (Map<?, ?>) response.getEntity();
  }

  private void assertProblem(
      Response response, int status, String title, String detail, Map<String, String> errors) {
    assertEquals(status, response.getStatus());
    assertEquals("application/problem+json", response.getMediaType().toString());
    assertEquals(
        Map.of(
            "type", "about:blank",
            "title", title,
            "status", status,
            "detail", detail,
            "errors", errors),
        body(response));
  }

  @Test
  void anUnauthenticatedRefusalIsA401() {
    assertProblem(
        problems.toResponse(Refusal.unauthenticated()),
        401,
        "Unauthorized",
        "Sign in required",
        Map.of());
  }

  @Test
  void aNotFoundRefusalIsA404() {
    assertProblem(
        problems.toResponse(Refusal.notFound()), 404, "Not Found", "Not found", Map.of());
  }

  @Test
  void aConflictRefusalIsA409WithItsDetail() {
    assertProblem(
        problems.toResponse(Refusal.conflict("Order is now delivered")),
        409,
        "Conflict",
        "Order is now delivered",
        Map.of());
  }

  @Test
  void aFieldRefusalIsA422WithItsFieldKey() {
    assertProblem(
        problems.toResponse(Refusal.field("lines[1].quantity", "Use at least 0.001")),
        422,
        "Unprocessable Content",
        "Check the submitted fields",
        Map.of("lines[1].quantity", "Use at least 0.001"));
  }

  @Test
  void anInvalidRefusalWithNoFieldIsA422WithItsDetailAndNoErrors() {
    assertProblem(
        problems.toResponse(Refusal.invalid("Ordering is closed")),
        422,
        "Unprocessable Content",
        "Ordering is closed",
        Map.of());
  }

  @Test
  void anUnavailableRefusalIsA503WithItsDetail() {
    assertProblem(
        problems.toResponse(Refusal.unavailable("PayMongo did not answer. Try again.")),
        503,
        "Service Unavailable",
        "PayMongo did not answer. Try again.",
        Map.of());
  }

  @Test
  void anUnrelatedRuntimeExceptionIsStillTheGeneric500WithoutItsMessage() {
    Response response =
        problems.toResponse(new IllegalStateException("select * from app_user where id = 7"));
    assertProblem(
        response, 500, "Internal Server Error", "The request could not be completed", Map.of());
    assertFalse(body(response).toString().contains("app_user"));
  }
}
