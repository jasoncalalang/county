package ph.com.ridgewell.county.api;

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
}
