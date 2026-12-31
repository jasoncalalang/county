package ph.com.ridgewell.county.persistence;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The owner's order list: a page of order summaries in the order the dashboard shows them, with
 * the reseller's name and the lines of each order. The tenant comes from the verified subject.
 */
@ApplicationScoped
public class OrderLists {
  @Inject Branches branches;
  @Inject Orders orders;
  @Inject Receivables receivables;
  @Inject Tenants tenants;

  // The rank of a status is its place in OrderRules.Status; the status texts are bound, never
  // written into the query.
  private static final String RANK = rank();
  private static final String ORDERS = "select o from SalesOrder o where o.tenantId = :tenant";
  private static final String ON_DATE = " and o.deliveryDate = :date";
  private static final String WITH_STATUS = " and o.status = :status";
  private static final String SEARCH =
      " and (o.resellerId in (select r.id from Reseller r where r.tenantId = :tenant and "
          + Search.matches("r.name")
          + ")";
  private static final String OR_NUMBER = " or o.number = :number";
  private static final String AFTER =
      " and (" + RANK + " > :keyRank or " + RANK + " = :keyRank and o.number < :keyNumber)";
  private static final String ORDER = " order by " + RANK + ", o.number desc";

  private static final Results.StatusCount NONE =
      new Results.StatusCount(0, BigDecimal.ZERO.setScale(2));

  private static String rank() {
    var rank = new StringBuilder("case o.status");
    for (var status : OrderRules.Status.values())
      rank.append(" when :rank").append(status.ordinal()).append(" then ").append(status.ordinal());
    return rank.append(" end").toString();
  }

  /**
   * Placed orders first, then confirmed, delivered and cancelled, the highest number first within
   * a status: a page of those of one delivery date, one status and one branch, if given, and of the
   * resellers whose name has the search text or the order whose number it is, if there is a search.
   */
  @Transactional
  public Results.Page<Results.OrderSummary, Paging.OrderKey> page(
      String subject,
      String date,
      String status,
      Requests.NamedBranch named,
      Paging.Request<Paging.OrderKey> request) {
    long tenant = tenants.of(subject).id;
    var at = branches.every(tenant, named);
    var after = request.after();
    var search = request.search();
    // Written as the screen writes it: 12 or #12.
    OptionalLong number = search.map(text -> Paging.number(text, "#")).orElse(OptionalLong.empty());
    var query =
        SalesOrder.getEntityManager()
            .createQuery(
                ORDERS
                    + (date != null ? ON_DATE : "")
                    + (status != null ? WITH_STATUS : "")
                    + at.on("o.branchId")
                    + (search.isPresent() ? SEARCH + (number.isPresent() ? OR_NUMBER : "") + ")" : "")
                    + (after.isPresent() ? AFTER : "")
                    + ORDER,
                SalesOrder.class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    for (var each : OrderRules.Status.values())
      query.setParameter("rank" + each.ordinal(), each.wire());
    if (date != null) query.setParameter("date", Orders.date(date));
    if (status != null) query.setParameter("status", statusValue(status).wire());
    at.bind(query);
    Search.bind(query, search);
    number.ifPresent(n -> query.setParameter("number", n));
    after.ifPresent(
        key ->
            query
                .setParameter("keyRank", key.status().ordinal())
                .setParameter("keyNumber", key.number()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> summaries(tenant, page),
        last -> new Paging.OrderKey(last.currentStatus(), last.number));
  }

  /**
   * How many orders each status has, and what they come to, for one delivery date or for all and at
   * one branch or at every one, in one grouped query; and the earliest delivery date among the
   * placed and confirmed ones.
   */
  @Transactional
  public Results.OrderCounts counts(String subject, String date, Requests.NamedBranch named) {
    long tenant = tenants.of(subject).id;
    var at = branches.every(tenant, named);
    var query =
        SalesOrder.getEntityManager()
            .createQuery(
                "select o.status, count(o), sum(o.total), min(o.deliveryDate) from SalesOrder o"
                    + " where o.tenantId = :tenant"
                    + (date != null ? ON_DATE : "")
                    + at.on("o.branchId")
                    + " group by o.status",
                Object[].class)
            .setParameter("tenant", tenant);
    at.bind(query);
    if (date != null) query.setParameter("date", Orders.date(date));
    Map<OrderRules.Status, Results.StatusCount> counts = new EnumMap<>(OrderRules.Status.class);
    LocalDate earliest = null;
    for (Object[] row : query.getResultList()) {
      var status = Wire.parse(OrderRules.Status.class, (String) row[0]);
      counts.put(status, new Results.StatusCount((Long) row[1], (BigDecimal) row[2]));
      var firstDay = (LocalDate) row[3];
      if (OrderRules.OPEN.contains(status)
          && (earliest == null || firstDay.isBefore(earliest))) earliest = firstDay;
    }
    return new Results.OrderCounts(
        counts.getOrDefault(OrderRules.Status.PLACED, NONE),
        counts.getOrDefault(OrderRules.Status.CONFIRMED, NONE),
        counts.getOrDefault(OrderRules.Status.DELIVERED, NONE),
        counts.getOrDefault(OrderRules.Status.CANCELLED, NONE),
        earliest);
  }

  private List<Results.OrderSummary> summaries(long tenant, List<SalesOrder> found) {
    if (found.isEmpty()) return List.of();
    List<Long> ids = found.stream().map(o -> o.id).toList();
    Map<Long, List<Results.OrderItem>> items = new HashMap<>();
    for (OrderLine l :
        OrderLine.<OrderLine>list(
            "tenantId = ?1 and orderId in ?2", Sort.by("orderId").and("id"), tenant, ids))
      items
          .computeIfAbsent(l.orderId, k -> new ArrayList<>())
          .add(new Results.OrderItem(l.productName, l.variantLabel, l.unitName, l.quantity));
    Map<Long, String> names =
        orders.resellerNames(tenant, found.stream().map(o -> o.resellerId).toList());
    var money = receivables.ofOrders(tenant, ids);
    return found.stream()
        .map(
            o ->
                new Results.OrderSummary(
                    o.id,
                    o.number,
                    o.branchId,
                    o.resellerId,
                    names.get(o.resellerId),
                    o.placedAt,
                    o.deliveryDate,
                    o.currentStatus(),
                    o.total,
                    o.paid || money.get(o.id).state() == PaymentRules.State.PAID,
                    money.get(o.id).paid(),
                    money.get(o.id).due(),
                    money.get(o.id).state(),
                    o.note,
                    items.getOrDefault(o.id, List.of())))
        .toList();
  }

  private static OrderRules.Status statusValue(String value) {
    return Wire.exact(OrderRules.Status.class, value)
        .orElseThrow(
            () -> Refusal.field("status", "Use placed, confirmed, delivered or cancelled"));
  }
}
