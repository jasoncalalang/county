package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.BranchRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;

/** The branches of a business (ADR 0024). Each is guarded by the lock of the business row. */
@ApplicationScoped
class Branches {
  /** The branch a business has from the start, and the one meant where none is named. */
  Branch first(long tenantId) {
    return Branch.<Branch>find("tenantId = ?1 order by id", tenantId).firstResult();
  }

  /** The branch a request reads: the one it names, a closed one too, or the first. */
  Branch read(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> named(tenantId, id)).orElseGet(() -> first(tenantId));
  }

  /** What keeps a list to the branch a request names, a closed one too, or to the open ones. */
  OfBranch list(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> OfBranch.one(inTenant(tenantId, id))).orElse(OfBranch.OPEN);
  }

  /** What keeps a list to the branch a request names, or lets every one in, a closed one too. */
  OfBranch every(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> OfBranch.one(inTenant(tenantId, id))).orElse(OfBranch.EVERY);
  }

  /** The branch a save of the calendar changes: the open one it names, or the first. */
  Branch toChange(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> toChange(tenantId, id)).orElseGet(() -> first(tenantId));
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

  /**
   * Refuses what would move the stock of a closed branch. It is asked once the levels are held,
   * which a close holds too, and in a query of its own: a branch loaded before the wait would still
   * say what it was.
   */
  void checkOpen(long tenantId, long id) {
    boolean open =
        Branch.count("tenantId = ?1 and id = ?2 and active = true", tenantId, id) > 0;
    if (!open) throw Refusal.conflict(BranchRules.CLOSED);
  }

  /** An open branch to change, read once its business is locked for writing; 409 when closed. */
  Branch toChange(long tenantId, long id) {
    var branch = named(tenantId, id);
    if (!branch.active) throw Refusal.conflict(BranchRules.CLOSED);
    return branch;
  }

  /**
   * An open branch to put something at that names it, read once its business is held; a closed one
   * is refused on {@code branchId}.
   */
  Branch toJoin(long tenantId, long id) {
    var branch = named(tenantId, id);
    if (!branch.active) throw Refusal.field("branchId", BranchRules.CLOSED);
    return branch;
  }

  /** The branch something new is put at: the open one it names, or the only one there is. */
  Branch joined(long tenantId, Requests.NamedBranch named) {
    return named.id().map(id -> toJoin(tenantId, id)).orElseGet(() -> only(tenantId));
  }

  /**
   * The branch of a business that has one in all, closed ones counted: with two, what names none is
   * refused, or the first would be guessed of a business that means another.
   */
  Branch only(long tenantId) {
    var all = Branch.<Branch>find("tenantId = ?1 order by id", tenantId).page(0, 2).list();
    if (all.size() > 1) throw Refusal.field("branchId", "Choose a branch");
    return all.getFirst();
  }

  /** Whether a business has more than one branch, closed ones counted. */
  boolean several(long tenantId) {
    return Branch.count("tenantId", tenantId) > 1;
  }

  private static Branch named(long tenantId, long id) {
    return Branch.<Branch>find("tenantId = ?1 and id = ?2", tenantId, id)
        .firstResultOptional()
        .orElseThrow(Refusal::notFound);
  }

  /** The one open branch of a business, or none while two or more are open. */
  Optional<Long> onlyOpen(long tenantId) {
    var open = open(tenantId);
    return open.size() == 1 ? open.stream().findFirst() : Optional.empty();
  }

  /** The open branches of a business as they are now: no row is loaded. */
  Set<Long> open(long tenantId) {
    return Branch.getEntityManager()
        .createQuery(
            "select b.id from Branch b where b.tenantId = ?1 and b.active = true", Long.class)
        .setParameter(1, tenantId)
        .getResultStream()
        .collect(Collectors.toSet());
  }

  /** A branch of the business by its id; 404 for any other. No row is loaded. */
  long inTenant(long tenantId, long id) {
    return Branch.getEntityManager()
        .createQuery("select b.id from Branch b where b.tenantId = ?1 and b.id = ?2", Long.class)
        .setParameter(1, tenantId)
        .setParameter(2, id)
        .getResultStream()
        .findFirst()
        .orElseThrow(Refusal::notFound);
  }
}
