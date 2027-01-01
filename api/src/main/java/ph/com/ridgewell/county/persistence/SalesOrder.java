package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Wire;

/**
 * A reseller's order to the business: a sales order (ADR 0016). Lines, note, delivery date and
 * total never change after placement (ADR 0012).
 */
@Entity
@Table(name = "sales_order")
public class SalesOrder extends PanacheEntityBase {
  /** The statuses of an order that is still to be delivered, as stored. */
  static final List<String> OPEN = OrderRules.OPEN.stream().map(Wire::wire).toList();

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** The branch its reseller was at when it was placed, which dates it and delivers it. */
  @Column(name = "branch_id")
  public long branchId;

  @Column(name = "reseller_id")
  public long resellerId;

  public long number;

  @Column(name = "placed_at")
  public Instant placedAt;

  @Column(name = "delivery_date")
  public LocalDate deliveryDate;

  public String status = OrderRules.Status.PLACED.wire();
  public BigDecimal total;
  public String note = "";
  public boolean paid;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  @Column(name = "confirmed_at")
  public Instant confirmedAt;

  @Column(name = "delivered_at")
  public Instant deliveredAt;

  @Column(name = "cancelled_at")
  public Instant cancelledAt;

  @Column(name = "paid_at")
  public Instant paidAt;

  public OrderRules.Status currentStatus() {
    return Wire.parse(OrderRules.Status.class, status);
  }

  public void moveTo(OrderRules.Status target) {
    status = target.wire();
  }

  /** Whose order it is, or empty for none of the tenant's: read before its reseller is held. */
  static Optional<Long> resellerOf(long tenant, long id) {
    return getEntityManager()
        .createQuery(
            "select o.resellerId from SalesOrder o where o.tenantId = :tenant and o.id = :id",
            Long.class)
        .setParameter("tenant", tenant)
        .setParameter("id", id)
        .getResultStream()
        .findFirst();
  }

  /** Scoped to the tenant, and to the reseller when one is given. */
  public static Optional<SalesOrder> inTenant(
      long tenant, long id, Long reseller, LockModeType lock) {
    var query =
        reseller == null
            ? find("tenantId = ?1 and id = ?2", tenant, id)
            : find("tenantId = ?1 and id = ?2 and resellerId = ?3", tenant, id, reseller);
    return query.withLock(lock).singleResultOptional();
  }
}
