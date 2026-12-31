package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;

/** The branches of a business (ADR 0024). Each is guarded by the lock of the business row. */
@ApplicationScoped
class Branches {
  /** The branch a business has from the start, and the one meant where none is named. */
  Branch first(long tenantId) {
    return Branch.<Branch>find("tenantId = ?1 order by id", tenantId).firstResult();
  }

  /** The branch a reseller is at: it dates their orders, which are placed there. */
  Branch of(Reseller reseller) {
    return Branch.<Branch>find(
            "tenantId = ?1 and id = ?2", reseller.tenantId, reseller.branchId)
        .singleResult();
  }

  /** The id of the branch a request names, or of the first when it names none. */
  long at(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> inTenant(tenantId, id)).orElseGet(() -> first(tenantId).id);
  }

  /** A branch of the business by its id; 404 for any other. No row is loaded. */
  private static long inTenant(long tenantId, long id) {
    return Branch.getEntityManager()
        .createQuery("select b.id from Branch b where b.tenantId = ?1 and b.id = ?2", Long.class)
        .setParameter(1, tenantId)
        .setParameter(2, id)
        .getResultStream()
        .findFirst()
        .orElseThrow(Refusal::notFound);
  }
}
