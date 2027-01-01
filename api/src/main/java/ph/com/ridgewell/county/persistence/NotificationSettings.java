package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.NotificationRecords.Setting;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.mail.Mailbox;

/** Whether a member wants what happens by email (ADR 0028): their own to say, and nobody else's. */
@ApplicationScoped
public class NotificationSettings {
  private static final String SET =
      """
      insert into notification_setting (tenant_id, user_id, email, changed_at)
      values (:tenant, :user, :email, :now)
      on conflict (tenant_id, user_id)
        do update set email = excluded.email, changed_at = excluded.changed_at
      """;

  @Inject Clock clock;
  @Inject Mailbox mailbox;
  @Inject Tenants tenants;

  @Transactional
  public Setting of(String subject) {
    return setting(wantsEmail(tenants.caller(subject)));
  }

  /** The caller wants email, or no longer does. When they said so is kept each time. */
  @Transactional
  public Setting set(String subject, boolean email) {
    var caller = tenants.caller(subject);
    if (email && !mailbox.available())
      throw Refusal.unavailable("Email is not set up on this server");
    NotificationSetting.getEntityManager()
        .createNativeQuery(SET)
        .setParameter("tenant", caller.tenantId())
        .setParameter("user", caller.userId())
        .setParameter("email", email)
        .setParameter("now", Times.now(clock))
        .executeUpdate();
    return setting(email);
  }

  private static boolean wantsEmail(Caller caller) {
    return NotificationSetting.count(
            "tenantId = ?1 and userId = ?2 and email", caller.tenantId(), caller.userId())
        > 0;
  }

  private Setting setting(boolean email) {
    return new Setting(email, mailbox.available());
  }
}
