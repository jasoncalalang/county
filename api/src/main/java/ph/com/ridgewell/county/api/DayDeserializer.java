package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A day as text, YYYY-MM-DD and nothing else. Jackson's own reading also takes a list of numbers
 * and a signed year, which may be one PostgreSQL has no date for, as it has none for the year 0.
 */
class DayDeserializer extends StdScalarDeserializer<LocalDate> {
  private static final Pattern DAY = Pattern.compile("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}");

  DayDeserializer() {
    super(LocalDate.class);
  }

  @Override
  public LocalDate deserialize(JsonParser json, DeserializationContext context)
      throws IOException {
    if (json.hasToken(JsonToken.VALUE_STRING)) {
      var day = day(json.getText());
      if (day.isPresent()) return day.get();
    }
    return context.reportInputMismatch(this, "Not a day");
  }

  /** The day this text is, or none for any other text. */
  static Optional<LocalDate> day(String text) {
    if (!DAY.matcher(text).matches()) return Optional.empty();
    try {
      return Optional.of(LocalDate.parse(text));
    } catch (DateTimeException e) {
      // A month or a day that does not exist.
      return Optional.empty();
    }
  }
}
