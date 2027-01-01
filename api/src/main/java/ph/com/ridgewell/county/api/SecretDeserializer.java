package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import java.io.IOException;
import ph.com.ridgewell.county.domain.Secret;

/** Text that becomes a {@link Secret} as it is read, so that nothing after this can print it. */
class SecretDeserializer extends StdScalarDeserializer<Secret> {
  SecretDeserializer() {
    super(Secret.class);
  }

  @Override
  public Secret deserialize(JsonParser json, DeserializationContext context) throws IOException {
    if (json.hasToken(JsonToken.VALUE_STRING)) return new Secret(json.getText());
    return context.reportInputMismatch(String.class, "Not text");
  }
}
