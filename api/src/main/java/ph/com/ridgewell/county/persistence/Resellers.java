package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PhilippineMobile;
import ph.com.ridgewell.county.domain.Refusal;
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

  @Inject ResellerLinks links;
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
    search.ifPresent(text -> query.setParameter("pattern", Search.pattern(text)));
    after.ifPresent(
        key -> query.setParameter("keyName", key.lowerName()).setParameter("keyId", key.id()));
    List<Object[]> rows = query.getResultList();
    // The extra row says only that there is a next page; it is not returned.
    boolean more = rows.size() > request.limit();
    List<Object[]> page = more ? rows.subList(0, request.limit()) : rows;
    Map<Long, Instant> lastOrders =
        lastOrders(tenant, page.stream().map(row -> ((Reseller) row[0]).id).toList());
    Object[] last = page.isEmpty() ? null : page.getLast();
    return new Results.Page<>(
        page.stream()
            .map(row -> view((Reseller) row[0], lastOrders.get(((Reseller) row[0]).id)))
            .toList(),
        more ? new Paging.ResellerKey((String) last[1], ((Reseller) last[0]).id) : null);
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

  @Transactional
  public Results.Reseller create(String subject, String name, String mobileNumber) {
    long tenant = tenants.of(subject).id;
    String mobile = mobile(mobileNumber);
    var reseller = new Reseller();
    reseller.tenantId = tenant;
    links.issue(reseller);
    reseller.name = name.trim();
    reseller.mobile = mobile;
    reseller.persist();
    Reseller.flush();
    return view(reseller, null);
  }

  @Transactional
  public Results.Reseller update(String subject, long id, String name, String mobileNumber) {
    long tenant = tenants.of(subject).id;
    String mobile = mobile(mobileNumber);
    var reseller = locked(tenant, id);
    reseller.name = name.trim();
    reseller.mobile = mobile;
    Reseller.flush();
    return view(reseller, null);
  }

  @Transactional
  public Results.Reseller block(String subject, long id) {
    var reseller = locked(tenants.of(subject).id, id);
    reseller.status = ResellerStatus.BLOCKED.wire();
    Reseller.flush();
    return view(reseller, null);
  }

  /** Back to active if the reseller has ordered, else invited. The link is not touched. */
  @Transactional
  public Results.Reseller unblock(String subject, long id) {
    var reseller = locked(tenants.of(subject).id, id);
    reseller.status =
        (reseller.hasOrdered ? ResellerStatus.ACTIVE : ResellerStatus.INVITED).wire();
    Reseller.flush();
    return view(reseller, null);
  }

  /** A new token and a fresh 90 days. A blocked reseller stays blocked. */
  @Transactional
  public Results.Reseller reissueLink(String subject, long id) {
    var reseller = locked(tenants.of(subject).id, id);
    links.issue(reseller);
    Reseller.flush();
    return view(reseller, null);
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

  Results.Reseller view(Reseller r, Instant lastOrderAt) {
    return new Results.Reseller(
        r.id,
        r.name,
        r.mobile,
        r.currentStatus(),
        r.token,
        publicUrl.replaceAll("/$", "") + "/order/" + r.token,
        r.tokenExpiresAt,
        lastOrderAt,
        r.priceTierId);
  }
}
