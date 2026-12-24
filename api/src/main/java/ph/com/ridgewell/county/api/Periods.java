package ph.com.ridgewell.county.api;

import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.UriInfo;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import ph.com.ridgewell.county.domain.Period;

/**
 * The period of a file or a statement, {@code from} and {@code to}, read from the raw query as
 * {@link PageParams} reads its parameters, so a parameter that is present but empty is refused like
 * a missing one. A refusal is a 422 on the parameter's name that never repeats what was sent.
 */
final class Periods {
  private Periods() {}

  /**
   * The two parameters as the contract states them. Their bound values are not used: {@link #read}
   * reads the raw query, where an empty value is seen.
   */
  public static final class Query {
    @Parameter(
        required = true,
        description = "The first delivery date, included",
        schema = @Schema(type = SchemaType.STRING, format = "date"))
    @QueryParam("from")
    public String from;

    @Parameter(
        required = true,
        description = "The last delivery date, included; the period is at most 366 days",
        schema = @Schema(type = SchemaType.STRING, format = "date"))
    @QueryParam("to")
    public String to;
  }

  private static final String ENTER = "Enter a date such as 2026-11-05";
  private static final String NOT_ORDERED = "Use a date on or after the start date";
  private static final String TOO_LONG = "Use a period of at most " + Period.MAX_DAYS + " days";

  /** Exactly YYYY-MM-DD: no sign, no short month or day, nothing before or after. */
  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

  static Period read(UriInfo uri) {
    var query = uri.getQueryParameters();
    Map<String, String> errors = new TreeMap<>();
    LocalDate from = date(query, "from", errors);
    LocalDate to = date(query, "to", errors);
    if (!errors.isEmpty()) throw new Problem(422, "Check the submitted fields", errors);
    var period = new Period(from, to);
    switch (period.check()) {
      case NOT_ORDERED -> throw Problem.field("to", NOT_ORDERED);
      case TOO_LONG -> throw Problem.field("to", TOO_LONG);
      case ALLOWED -> {}
    }
    return period;
  }

  private static LocalDate date(
      MultivaluedMap<String, String> query, String name, Map<String, String> errors) {
    String text = query.getFirst(name);
    if (text != null && DATE.matcher(text).matches()) {
      try {
        return LocalDate.parse(text);
      } catch (DateTimeException e) {
        // A month or day out of range: refused below like any other text.
      }
    }
    errors.put(name, ENTER);
    return null;
  }
}
