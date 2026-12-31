package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ReportRows;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The rows of the owner's downloaded files, for a period of delivery dates (plan PI8). Each file is
 * one parameterised query inside the caller's tenant, which comes from the verified subject. It
 * reads only and takes no lock.
 */
@ApplicationScoped
public class Reports {
  @Inject Branches branches;
  @Inject Tenants tenants;

  /** What a file reads of orders {@code o}, and the order or the groups it reads them in. */
  private record Reading(String of, String by) {}

  private static final String IN_PERIOD =
      " where o.tenantId = :tenant and o.deliveryDate between :from and :to";

  /** Sales are what was delivered. */
  private static final String DELIVERED = " and o.status = :status";

  private static final Reading ORDER_LINES =
      new Reading(
          "select o.number, o.placedAt, o.deliveryDate, o.status, "
              + Receivables.PAID_OF
              + ", r.name, r.mobile,"
              + " l.productName, l.unitName, l.quantity, l.price, l.total, o.note,"
              + " l.contains, l.baseQuantity, l.baseUnitName, l.variantLabel, b.name, o.total"
              + " from OrderLine l"
              + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
              + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
              + " join Branch b on b.tenantId = o.tenantId and b.id = o.branchId",
          " order by o.deliveryDate, o.number, l.id");

  private static final Reading SALES_BY_RESELLER =
      new Reading(
          "select r.name, r.mobile, count(o.id), sum(o.total),"
              + " sum("
              + Receivables.PAID_OF
              + ")"
              + " from SalesOrder o"
              + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId",
          " group by r.id, r.name, r.mobile order by lower(r.name), r.id");

  private static final Reading SALES_BY_PRODUCT =
      new Reading(
          "select p.name, u.name, sum(l.baseQuantity), sum(l.total), v.label"
              + " from OrderLine l"
              + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
              + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
              + ProductVariant.OF_ORDER_LINE
              + Unit.OF_PRODUCT,
          " group by p.id, p.name, u.name, v.id, v.label order by p.id, v.id");

  private static final Reading SALES_BY_DATE =
      new Reading(
          "select o.deliveryDate, count(o.id), sum(o.total),"
              + " sum("
              + Receivables.PAID_OF
              + ")"
              + " from SalesOrder o",
          " group by o.deliveryDate order by o.deliveryDate");

  /**
   * Every line of every order whose delivery date is in the period, whatever its status. More than
   * {@link ReportRows#MAX_ROWS} is refused on {@code to}, never cut short.
   */
  @Transactional
  public ReportRows.OrderFile orderLines(
      String subject, Requests.NamedBranch named, Period period) {
    long tenant = tenants.caller(subject).tenantId();
    var lines = rows(tenant, ORDER_LINES, "", Map.of(), named, period);
    return new ReportRows.OrderFile(
        branches.several(tenant), lines.stream().map(Reports::orderLine).toList());
  }

  private static ReportRows.OrderLine orderLine(Object[] r) {
    var status = Wire.parse(OrderRules.Status.class, (String) r[3]);
    var money =
        PaymentRecords.OrderMoney.of(
            (BigDecimal) r[18], (BigDecimal) r[4], status == OrderRules.Status.CANCELLED);
    return new ReportRows.OrderLine(
        (Long) r[0],
        (Instant) r[1],
        (LocalDate) r[2],
        status,
        money.state() == PaymentRules.State.PAID,
        (String) r[5],
        (String) r[6],
        (String) r[7],
        (String) r[8],
        (BigDecimal) r[9],
        (BigDecimal) r[10],
        (BigDecimal) r[11],
        (String) r[12],
        (Integer) r[13],
        (BigDecimal) r[14],
        (String) r[15],
        (String) r[16],
        (String) r[17]);
  }

  /**
   * Each reseller with a delivered order in the period, by name as the database orders it, then
   * id. More than {@link ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.ResellerSales> salesByReseller(
      String subject, Requests.NamedBranch named, Period period) {
    return delivered(SALES_BY_RESELLER, subject, named, period).stream()
        .map(
            r -> {
              var sales = (BigDecimal) r[3];
              var paid = (BigDecimal) r[4];
              return new ReportRows.ResellerSales(
                  (String) r[0],
                  (String) r[1],
                  ((Number) r[2]).longValue(),
                  sales,
                  paid,
                  sales.subtract(paid));
            })
        .toList();
  }

  /**
   * Each variant on a delivered order in the period, under its product's current name and its own
   * current label, in the product's base unit and in price list order. More than {@link
   * ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.ProductSales> salesByProduct(
      String subject, Requests.NamedBranch named, Period period) {
    return delivered(SALES_BY_PRODUCT, subject, named, period).stream()
        .map(
            r ->
                new ReportRows.ProductSales(
                    (String) r[0],
                    (String) r[1],
                    (BigDecimal) r[2],
                    (BigDecimal) r[3],
                    (String) r[4]))
        .toList();
  }

  /**
   * Each delivery date in the period with a delivered order, by date. More than {@link
   * ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.DateSales> salesByDate(
      String subject, Requests.NamedBranch named, Period period) {
    return delivered(SALES_BY_DATE, subject, named, period).stream()
        .map(
            r -> {
              var sales = (BigDecimal) r[2];
              var paid = (BigDecimal) r[3];
              return new ReportRows.DateSales(
                  (LocalDate) r[0], ((Number) r[1]).longValue(), sales, paid, sales.subtract(paid));
            })
        .toList();
  }

  /** The rows of a file of sales, which are what was delivered. */
  private List<Object[]> delivered(
      Reading reading, String subject, Requests.NamedBranch named, Period period) {
    return rows(
        tenants.caller(subject).tenantId(),
        reading,
        DELIVERED,
        Map.of("status", OrderRules.Status.DELIVERED.wire()),
        named,
        period);
  }

  /**
   * The rows of a file of the business and the period, at the branch named or at every one, read
   * with one row more than a file holds so that a period with too many is refused on {@code to},
   * never cut short.
   */
  private List<Object[]> rows(
      long tenant,
      Reading reading,
      String condition,
      Map<String, String> bound,
      Requests.NamedBranch named,
      Period period) {
    var at = branches.every(tenant, named);
    var query =
        SalesOrder.getEntityManager()
            .createQuery(
                reading.of() + IN_PERIOD + condition + at.on("o.branchId") + reading.by(),
                Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setMaxResults(ReportRows.MAX_ROWS + 1);
    bound.forEach(query::setParameter);
    at.bind(query);
    var rows = query.getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows;
  }
}
