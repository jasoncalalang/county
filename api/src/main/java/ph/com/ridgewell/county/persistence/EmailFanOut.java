package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.mail.Mailbox;

/** Makes of something that happened the emails that are to go of it (ADR 0028). */
@ApplicationScoped
public class EmailFanOut {
  /** One that another round has in hand is left to it: nobody waits. */
  private static final String OLDEST =
      "select * from notification where dispatched_at is null order by id limit 1"
          + " for update skip locked";

  private static final String SEEN_TO =
      "update notification set dispatched_at = :now where id = :id";

  @Inject Clock clock;
  @Inject EmailDays days;
  @Inject Mailbox mailbox;

  /** Sees to the oldest event that nobody saw to, and says whether there was one. */
  @Transactional
  boolean next() {
    var oldest = oldest();
    oldest.ifPresent(event -> seeTo(event, Times.now(clock)));
    return oldest.isPresent();
  }

  private static Optional<Notification> oldest() {
    List<?> rows =
        Notification.getEntityManager()
            .createNativeQuery(OLDEST, Notification.class)
            .getResultList();
    return rows.stream().map(Notification.class::cast).findFirst();
  }

  private void seeTo(Notification event, Instant now) {
    if (mailbox.available() && NotificationRules.worthEmail(event.at, now)) makeEmails(event, now);
    Notification.getEntityManager()
        .createNativeQuery(SEEN_TO)
        .setParameter("now", now)
        .setParameter("id", event.id)
        .executeUpdate();
  }

  /** For everyone who wants it, or for nobody when the day has no room for that many. */
  private void makeEmails(Notification event, Instant now) {
    var wanting = NotificationSetting.wantEmail(event.tenantId);
    if (NotificationRules.makesEmail(days.of(event), wanting.size()))
      for (long user : wanting) EmailDelivery.of(event, user, now).persist();
  }
}
