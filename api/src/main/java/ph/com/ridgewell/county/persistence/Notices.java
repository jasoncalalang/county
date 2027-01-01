package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * Writes what members are told of (ADR 0028): one row for each event of the other side's, in the
 * event's own transaction, from what its caller holds.
 */
@ApplicationScoped
public class Notices {
  /** A reseller placed an order. */
  public void placed(SalesOrder order) {
    throw new UnsupportedOperationException();
  }
}
