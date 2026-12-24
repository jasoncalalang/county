package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ReportRows;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The rows of the owner's downloaded files, for a period of delivery dates (plan PI8). Each file is
 * one parameterised query inside the caller's tenant, which comes from the verified subject. It
 * reads only and takes no lock.
 */
@ApplicationScoped
public class Reports {
  @Inject Tenants tenants;

  private static final String ORDER_LINES =
      "select o.number, o.placedAt, o.deliveryDate, o.status, o.paid, r.name, r.mobile,"
          + " l.productName, l.unitName, l.quantity, l.price, l.total, o.note,"
          + " l.contains, l.baseQuantity, l.baseUnitName, l.variantLabel"
          + " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " order by o.deliveryDate, o.number, l.id";

  private static final String SALES_BY_RESELLER =
      "select r.name, r.mobile, count(o.id), sum(o.total),"
          + " sum(case when o.paid = true then o.total else 0 end)"
          + " from SalesOrder o"
          + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by r.id, r.name, r.mobile order by lower(r.name), r.id";

  private static final String SALES_BY_PRODUCT =
      "select p.name, u.name, sum(l.baseQuantity), sum(l.total), v.label"
          + " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + " join SellingUnit s on s.tenantId = l.tenantId and s.id = l.sellingUnitId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + Unit.OF_PRODUCT
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by p.id, p.name, u.name, v.id, v.label order by p.id, v.id";

  private static final String SALES_BY_DATE =
      "select o.deliveryDate, count(o.id), sum(o.total),"
          + " sum(case when o.paid = true then o.total else 0 end)"
          + " from SalesOrder o"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by o.deliveryDate order by o.deliveryDate";

  /**
   * Every line of every order whose delivery date is in the period, whatever its status. More than
   * {@link ReportRows#MAX_ROWS} is refused on {@code to}, never cut short.
   */
  @Transactional
  public List<ReportRows.OrderLine> orderLines(String subject, Period period) {
    return rows(query(ORDER_LINES), subject, period).stream()
        .map(
            r ->
                new ReportRows.OrderLine(
                    (Long) r[0],
                    (Instant) r[1],
                    (LocalDate) r[2],
                    Wire.parse(OrderRules.Status.class, (String) r[3]),
                    (Boolean) r[4],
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
                    (String) r[16]))
        .toList();
  }

  /**
   * Each reseller with a delivered order in the period, by name as the database orders it, then
   * id. More than {@link ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.ResellerSales> salesByReseller(String subject, Period period) {
    return rows(delivered(SALES_BY_RESELLER), subject, period).stream()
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
  public List<ReportRows.ProductSales> salesByProduct(String subject, Period period) {
    return rows(delivered(SALES_BY_PRODUCT), subject, period).stream()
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
  public List<ReportRows.DateSales> salesByDate(String subject, Period period) {
    return rows(delivered(SALES_BY_DATE), subject, period).stream()
        .map(
            r -> {
              var sales = (BigDecimal) r[2];
              var paid = (BigDecimal) r[3];
              return new ReportRows.DateSales(
                  (LocalDate) r[0], ((Number) r[1]).longValue(), sales, paid, sales.subtract(paid));
            })
        .toList();
  }

  private static TypedQuery<Object[]> query(String jpql) {
    return SalesOrder.getEntityManager().createQuery(jpql, Object[].class);
  }

  /** A query of delivered orders only: sales are what was delivered. */
  private static TypedQuery<Object[]> delivered(String jpql) {
    return query(jpql).setParameter("status", OrderRules.Status.DELIVERED.wire());
  }

  /**
   * The rows of a file in the caller's tenant and the period, read with one row more than a file
   * holds so that a period with too many is refused on {@code to}, never cut short.
   */
  private List<Object[]> rows(TypedQuery<Object[]> query, String subject, Period period) {
    var rows =
        query
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setMaxResults(ReportRows.MAX_ROWS + 1)
            .getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows;
  }
}
