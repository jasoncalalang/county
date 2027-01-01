package ph.com.ridgewell.county.domain;

import java.util.Map;
import java.util.function.Supplier;

/**
 * A request the business rules refuse. Services throw it; only the {@code api} package turns it
 * into an HTTP status and a body, so it knows no status code. A field refusal names the field it
 * is about, as a JSON path such as {@code lines[0].quantity}.
 */
public final class Refusal extends RuntimeException {
  public enum Kind {
    UNAUTHENTICATED,
    NOT_FOUND,
    CONFLICT,
    INVALID,
    UNAVAILABLE
  }

  private final Kind kind;
  private final String detail;
  private final Map<String, String> errors;

  private Refusal(Kind kind, String detail, Map<String, String> errors) {
    super(detail);
    this.kind = kind;
    this.detail = detail;
    this.errors = Map.copyOf(errors);
  }

  public static Refusal unauthenticated() {
    return new Refusal(Kind.UNAUTHENTICATED, "Sign in required", Map.of());
  }

  /** The row does not exist, or belongs to someone else: the caller cannot tell which. */
  public static Refusal notFound() {
    return new Refusal(Kind.NOT_FOUND, "Not found", Map.of());
  }

  public static Refusal conflict(String detail) {
    return new Refusal(Kind.CONFLICT, detail, Map.of());
  }

  /** One field is invalid, with the message shown beside it. */
  public static Refusal field(String name, String message) {
    return new Refusal(Kind.INVALID, "Check the submitted fields", Map.of(name, message));
  }

  /** Several fields are invalid at once, each with the message shown beside it. */
  public static Refusal fields(Map<String, String> errors) {
    return new Refusal(Kind.INVALID, "Check the submitted fields", errors);
  }

  /** The request is refused as a whole, with no field to blame. */
  public static Refusal invalid(String detail) {
    return new Refusal(Kind.INVALID, detail, Map.of());
  }

  /** What was asked needs something that is not there now: another company's service, or a setting. */
  public static Refusal unavailable(String detail) {
    return new Refusal(Kind.UNAVAILABLE, detail, Map.of());
  }

  public Kind kind() {
    return kind;
  }

  public String detail() {
    return detail;
  }

  public Map<String, String> errors() {
    return errors;
  }

  /** What a rule answers, or its refusal beside the field. */
  public static <T> T within(String field, Supplier<T> rule) {
    try {
      return rule.get();
    } catch (IllegalArgumentException e) {
      throw field(field, e.getMessage());
    }
  }
}
