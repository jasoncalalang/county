package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.LocalTime;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;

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

  /**
   * The first branch's cut-off and, below, its delivery days, written for the release before
   * branches (ADR 0024) and read by nothing here: {@link Branch} has them.
   */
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

  /** Next visible purchase order number, a sequence of its own. */
  @Column(name = "next_purchase_number")
  public long nextPurchaseNumber = 1;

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

  /** Sets the name, cut-off and delivery days a settings form carries, or throws its field errors. */
  public void applySettings(Requests.Settings input) {
    name = input.name().trim();
    cutoff = cutoff(input.cutoff());
    deliveryDays = input.deliveryDays().toArray(Integer[]::new);
  }

  /** Repeats its first branch's cut-off and delivery days, which the release before reads here. */
  void follow(Branch first) {
    cutoff = first.cutoff;
    deliveryDays = first.deliveryDays.clone();
  }

  /** A cut-off time such as {@code 16:00}, or a field error. */
  public static LocalTime cutoff(String value) {
    try {
      return LocalTime.parse(value);
    } catch (java.time.DateTimeException | NullPointerException e) {
      throw Refusal.field("cutoff", "Enter a time such as 16:00");
    }
  }
}
