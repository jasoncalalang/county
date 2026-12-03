package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.LocalTime;

/** The tenant. Every other row carries its id. */
@Entity
@Table(name = "business")
public class Business extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "owner_user_id")
  public long ownerUserId;

  public String name;
  public LocalTime cutoff;

  @Column(name = "delivery_days")
  public Integer[] deliveryDays;

  /** Ordering hours, both null when ordering is open all day. */
  @Column(name = "order_window_start")
  public LocalTime orderWindowStart;

  @Column(name = "order_window_end")
  public LocalTime orderWindowEnd;

  /** Weekdays, 1 Monday to 7 Sunday, on which orders are not taken. */
  @Column(name = "restricted_days")
  public Integer[] restrictedDays = new Integer[0];

  /** Next visible order number. Rolled-back placements never consume one. */
  @Column(name = "next_order_number")
  public long nextOrderNumber = 1;

  /** Next visible quote number, a sequence separate from orders. */
  @Column(name = "next_quote_number")
  public long nextQuoteNumber = 1;

  public static Business ownedBy(long userId) {
    return find("ownerUserId", userId).firstResult();
  }

  /** The owner's business read under {@code lock}: the row is as it is when the lock is granted. */
  public static Business ownedBy(long userId, LockModeType lock) {
    return find("ownerUserId", userId).withLock(lock).firstResult();
  }

  /**
   * The id of the business a user owns, or null. It selects the id only, so no Business is loaded
   * into the session: a request that locks the row afterwards reads it as committed.
   */
  public static Long idOwnedBy(long userId) {
    return getEntityManager()
        .createQuery("select b.id from Business b where b.ownerUserId = :user", Long.class)
        .setParameter("user", userId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }
}
