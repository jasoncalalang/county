package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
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
    if (json.hasToken(JsonToken.VALUE_STRING) && DAY.matcher(json.getText()).matches()) {
      try {
        return LocalDate.parse(json.getText());
      } catch (DateTimeException e) {
        // A month or a day that does not exist: refused below like any other text.
      }
    }
    return context.reportInputMismatch(this, "Not a day");
  }
}
