package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** The branches of a business (ADR 0024). Each is guarded by the lock of the business row. */
@ApplicationScoped
class Branches {
  /** The branch a business has from the start, and the one meant where none is named. */
  Branch first(long tenantId) {
    return Branch.<Branch>find("tenantId = ?1 order by id", tenantId).firstResult();
  }
}
