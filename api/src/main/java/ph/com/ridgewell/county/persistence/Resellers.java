package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PhilippineMobile;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.ResellerStatus;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's resellers: list, create, update, and the block, unblock and reissue actions. The
 * tenant comes from the verified subject. Each change locks the reseller, which is the first lock
 * of every workflow (ADR 0013).
 */
@ApplicationScoped
public class Resellers {
  @ConfigProperty(name = "county.public-url")
  String publicUrl;

  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject ResellerLinks links;
  @Inject Receivables receivables;
  @Inject Tenants tenants;

  // The name is lower-cased by the database, here and in the key, and never in Java: PostgreSQL and
  // Java disagree on some letters, and a key that sorts differently from the column skips rows.
  private static final String RESELLERS =
      "select r, lower(r.name) from Reseller r where r.tenantId = :tenant";
  private static final String SEARCH = " and " + Search.matches("r.name");
  private static final String AFTER =
      " and (lower(r.name) > :keyName or lower(r.name) = :keyName and r.id > :keyId)";
  private static final String ORDER = " order by lower(r.name), r.id";

  /** By name ignoring case, then by id: a page of those whose name has the search text, if any. */
  @Transactional
  public Results.Page<Results.Reseller, Paging.ResellerKey> list(
      String subject, Paging.Request<Paging.ResellerKey> request) {
    long tenant = tenants.of(subject).id;
    var after = request.after();
    var search = request.search();
    var query =
        Reseller.getEntityManager()
            .createQuery(
                RESELLERS + (search.isPresent() ? SEARCH : "") + (after.isPresent() ? AFTER : "") + ORDER,
                Object[].class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    Search.bind(query, search);
    after.ifPresent(
        key -> query.setParameter("keyName", key.lowerName()).setParameter("keyId", key.id()));
    return Paging.page(
        query.<Object[]>getResultList(),
        request.limit(),
        page -> {
          var resellers = page.stream().map(row -> (Reseller) row[0]).toList();
          var ids = resellers.stream().map(r -> r.id).toList();
          Map<Long, Instant> lastOrders = lastOrders(tenant, ids);
          var accounts = receivables.ofResellers(tenant, ids);
          return resellers.stream()
              .map(r -> view(r, lastOrders.get(r.id), accounts.get(r.id)))
              .toList();
        },
        last -> new Paging.ResellerKey((String) last[1], ((Reseller) last[0]).id));
  }

  /** When each of these resellers last ordered; one that has not ordered is not in the map. */
  private static Map<Long, Instant> lastOrders(long tenant, List<Long> resellers) {
    Map<Long, Instant> lastOrders = new HashMap<>();
    if (resellers.isEmpty()) return lastOrders;
    for (Object[] row :
        SalesOrder.getEntityManager()
            .createQuery(
                "select o.resellerId, max(o.placedAt) from SalesOrder o"
                    + " where o.tenantId = ?1 and o.resellerId in ?2 group by o.resellerId",
                Object[].class)
            .setParameter(1, tenant)
            .setParameter(2, resellers)
            .getResultList()) lastOrders.put((Long) row[0], (Instant) row[1]);
    return lastOrders;
  }

  /** Creates a reseller at a branch, read with the business held: a close waits for this. */
  @Transactional
  public Results.Reseller create(
      String subject, Requests.NamedBranch at, String name, String mobileNumber) {
    var caller = tenants.caller(subject);
    Business.findById(caller.tenantId(), PESSIMISTIC_READ);
    var branch = branches.joined(caller.tenantId(), at);
    return add(caller, branch, Times.now(clock), name, mobile(mobileNumber));
  }

  /**
   * Creates and records one reseller at a branch of the caller's business, with a link issued at
   * {@code at}, in the transaction of its service. The mobile number is already in the stored form.
   */
  Results.Reseller add(
      Caller caller, Branch branch, Instant at, String name, String mobile) {
    var reseller = new Reseller();
    reseller.tenantId = caller.tenantId();
    reseller.branchId = branch.id;
    links.issue(reseller, at);
    reseller.name = name.trim();
    reseller.mobile = mobile;
    reseller.persist();
    Reseller.flush();
    record(caller, at, Audit.Action.RESELLER_CREATED, reseller.id);
    return view(reseller);
  }

  @Transactional
  public Results.Reseller update(String subject, long id, String name, String mobileNumber) {
    var caller = tenants.caller(subject);
    String mobile = mobile(mobileNumber);
    var reseller = locked(caller.tenantId(), id);
    var before = view(reseller);
    reseller.name = name.trim();
    reseller.mobile = mobile;
    Reseller.flush();
    var after = view(reseller);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.RESELLER_UPDATED,
        Audit.Target.reseller(id),
        AuditChanges.reseller(before, after));
    return after;
  }

  /** Blocks the reseller; blocking one already blocked changes nothing and records nothing. */
  @Transactional
  public Results.Reseller block(String subject, long id) {
    var caller = tenants.caller(subject);
    var reseller = locked(caller.tenantId(), id);
    String before = reseller.status;
    reseller.status = ResellerStatus.BLOCKED.wire();
    Reseller.flush();
    if (!reseller.status.equals(before))
      record(caller, Times.now(clock), Audit.Action.RESELLER_BLOCKED, id);
    return view(reseller);
  }

  /**
   * Back to active if the reseller has ordered, else invited. The link is not touched. Unblocking
   * one that is not blocked changes nothing and records nothing.
   */
  @Transactional
  public Results.Reseller unblock(String subject, long id) {
    var caller = tenants.caller(subject);
    var reseller = locked(caller.tenantId(), id);
    String before = reseller.status;
    reseller.status =
        (reseller.hasOrdered ? ResellerStatus.ACTIVE : ResellerStatus.INVITED).wire();
    Reseller.flush();
    if (!reseller.status.equals(before))
      record(caller, Times.now(clock), Audit.Action.RESELLER_UNBLOCKED, id);
    return view(reseller);
  }

  /**
   * A new token and a fresh 90 days. A blocked reseller stays blocked. The time is read once,
   * after the reseller's lock, for the link and its entry.
   */
  @Transactional
  public Results.Reseller reissueLink(String subject, long id) {
    var caller = tenants.caller(subject);
    var reseller = locked(caller.tenantId(), id);
    Instant at = Times.now(clock);
    links.issue(reseller, at);
    Reseller.flush();
    record(caller, at, Audit.Action.RESELLER_LINK_REISSUED, id);
    return view(reseller);
  }

  /** An entry for an action on the reseller that records no field. */
  private void record(Caller caller, Instant at, Audit.Action action, long reseller) {
    auditLog.record(caller, at, action, Audit.Target.reseller(reseller), List.of());
  }

  private static Reseller locked(long tenant, long id) {
    return Reseller.inTenant(tenant, id, PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  private static String mobile(String mobileNumber) {
    try {
      return PhilippineMobile.normalize(mobileNumber);
    } catch (IllegalArgumentException e) {
      throw Refusal.field("mobile", e.getMessage());
    }
  }

  /** A reseller as every answer but the list has it: with no last order and no account. */
  Results.Reseller view(Reseller r) {
    return view(r, null, new PaymentRecords.Account(null, null));
  }

  private Results.Reseller view(
      Reseller r, Instant lastOrderAt, PaymentRecords.Account account) {
    return new Results.Reseller(
        r.id,
        r.name,
        r.mobile,
        r.currentStatus(),
        r.token,
        publicUrl.replaceAll("/$", "") + "/order/" + r.token,
        r.tokenExpiresAt,
        lastOrderAt,
        r.priceTierId,
        Arrays.stream(r.deliveryDays).sorted().toList(),
        r.branchId,
        account.owed(),
        account.credit());
  }
}
