package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

/** Up to where each member has read what they are told of (ADR 0028). */
@ApplicationScoped
public class NotificationMarks {
  /**
   * One statement, so two marks at once leave the higher. It never goes back, and no further than
   * what has happened: a business that was told nothing yet gets no mark.
   */
  private static final String READ =
      """
      insert into notification_read (tenant_id, user_id, read_to)
      select :tenant, :user, least(:upTo, max(id)) from notification where tenant_id = :tenant
      having max(id) is not null
      on conflict (tenant_id, user_id)
        do update set read_to = greatest(notification_read.read_to, excluded.read_to)
      """;

  @Inject Tenants tenants;

  /** The caller has read everything up to this id. */
  @Transactional
  public void read(String subject, long upTo) {
    var caller = tenants.caller(subject);
    NotificationRead.getEntityManager()
        .createNativeQuery(READ)
        .setParameter("tenant", caller.tenantId())
        .setParameter("user", caller.userId())
        .setParameter("upTo", upTo)
        .executeUpdate();
  }
}
