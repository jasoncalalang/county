package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Optional;
import ph.com.ridgewell.county.domain.BranchRules;
import ph.com.ridgewell.county.domain.Requests;

/** What a request says of a branch (ADR 0024). */
public final class BranchInputs {
  private BranchInputs() {}

  /** A new branch: its calendar starts as the first one's is. */
  public record NewBranch(
      @NotBlank @Size(max = BranchRules.NAME_MAX) @Storable String name) {}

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
