package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.Arrays;
import java.util.List;
import ph.com.ridgewell.county.domain.BranchResult;

/** The branches of the caller's business, closed ones too, as they were added. */
@ApplicationScoped
public class BranchLists {
  @Inject Tenants tenants;

  @Transactional
  public List<BranchResult> all(String subject) {
    List<Branch> branches =
        Branch.list("tenantId = ?1 order by id", tenants.caller(subject).tenantId());
    return branches.stream().map(b -> of(b, branches.getFirst().id)).toList();
  }

  /** A branch as the owner sees it, of a business whose first has this id. */
  static BranchResult of(Branch b, long first) {
    return new BranchResult(
        b.id, b.name, b.cutoff, Arrays.asList(b.deliveryDays), b.active, b.id == first);
  }
}
