package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.BranchRules;
import ph.com.ridgewell.county.domain.Requests;

/** What a request says of a branch (ADR 0024). */
public final class BranchInputs {
  private BranchInputs() {}

  /** A new branch: its calendar starts as the first one's is. */
  public record NewBranch(
      @NotBlank @Size(max = BranchRules.NAME_MAX) @Storable String name) {}

  /** The whole of a branch the owner sets; its weekday cut-offs and days off are the calendar's. */
  public record BranchEdit(
      @NotBlank @Size(max = BranchRules.NAME_MAX) @Storable String name,
      @NotNull String cutoff,
      @NotEmpty Set<@NotNull @Min(1) @Max(7) Integer> deliveryDays) {
    Requests.Settings toSettings() {
      return new Requests.Settings(name, cutoff, deliveryDays);
    }
  }

  /** Where a reseller moves to. */
  public record ResellerBranch(
      @NotNull @Positive @JsonDeserialize(using = Id.class) Long branchId) {}

  /** A new reseller, at a branch. */
  public record NewReseller(
      @Schema(nullable = true, description = OR_THE_ONLY)
          @JsonDeserialize(using = Id.class)
          @Positive
          Long branchId,
      @NotBlank @Size(max = 80) @Storable String name,
      @NotBlank String mobile) {}

  static final String OR_THE_ONLY =
      "Where; may be left out while the business has one branch in all, closed ones counted";

  static final String OF_THE_FIRST = "Of which branch; left out for the first";

  static final String OF_EVERY = "Of which branch, a closed one too; left out for every one";

  static final String OF_THE_ONLY_OPEN =
      "Where the stock is told of; left out for the only open branch, and null with two or more";

  static final String OF_THE_OPEN = "Of which branch, a closed one too; left out for every open one";

  /** The branch of a body that may leave it out, null then. */
  static Requests.NamedBranch named(Long branchId) {
    return new Requests.NamedBranch(Optional.ofNullable(branchId));
  }

  /**
   * A branch as a number and nothing else. Jackson's own reading takes empty text for a number left
   * out, and that would mean the only branch.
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
