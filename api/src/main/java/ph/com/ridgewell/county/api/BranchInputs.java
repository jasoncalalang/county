package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import java.io.IOException;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Requests;

/** What a request says of a branch (ADR 0024). */
final class BranchInputs {
  private BranchInputs() {}

  static final String OR_THE_FIRST = "Where; left out for the first branch of the business";

  /** The branch of a body that may leave it out, null then. */
  static Requests.NamedBranch named(Long branchId) {
    return new Requests.NamedBranch(Optional.ofNullable(branchId));
  }

  /**
   * A branch as a number and nothing else. Jackson's own reading takes empty text for a number left
   * out, and that would mean the first branch.
   */
  static class Id extends StdScalarDeserializer<Long> {
    Id() {
      super(Long.class);
    }

    @Override
    public Long deserialize(JsonParser json, DeserializationContext context) throws IOException {
      if (json.hasToken(JsonToken.VALUE_NUMBER_INT)) return json.getLongValue();
      return context.reportInputMismatch(this, "Not a branch");
    }
  }
}
