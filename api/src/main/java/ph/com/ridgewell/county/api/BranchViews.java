package ph.com.ridgewell.county.api;

import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.BranchResult;

/** The wire form of the business's branches (ADR 0024). */
public final class BranchViews {
  private BranchViews() {}

  @Schema(name = "BranchView", description = "A place the business delivers from")
  public record Branch(
      long id,
      String name,
      @Schema(format = "time") String cutoff,
      @Schema(description = "Weekdays, 1 Monday to 7 Sunday") List<Integer> deliveryDays,
      @Schema(description = "A closed branch is kept for what names it, and takes nothing new")
          boolean active,
      @Schema(description = "The one the business has from the start: it is never closed")
          boolean first) {}

  static Branch branch(BranchResult b) {
    return new Branch(
        b.id(), b.name(), WireTimes.clock(b.cutoff()), b.deliveryDays(), b.active(), b.first());
  }
}
