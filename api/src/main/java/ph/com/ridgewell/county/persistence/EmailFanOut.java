package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import ph.com.ridgewell.county.mail.Mailbox;

/** Makes of something that happened the emails that are to go of it (ADR 0028). */
@ApplicationScoped
public class EmailFanOut {
  private static final String OLDEST =
      "select * from notification where dispatched_at is null order by id limit 1";

  private static final String SEEN_TO =
      "update notification set dispatched_at = :now where id = :id";

  @Inject Clock clock;
  @Inject Mailbox mailbox;

  /** Sees to the oldest event that nobody saw to, and says whether there was one. */
  @Transactional
  boolean next() {
    var oldest = oldest();
    oldest.ifPresent(event -> seeTo(event, Times.now(clock)));
    return oldest.isPresent();
  }

  private static Optional<Notification> oldest() {
    return Notification.getEntityManager()
        .createNativeQuery(OLDEST, Notification.class)
        .getResultStream()
        .findFirst();
  }

  private void seeTo(Notification event, Instant now) {
    if (mailbox.available())
      for (long user : NotificationSetting.wantEmail(event.tenantId))
        EmailDelivery.of(event, user, now).persist();
    Notification.getEntityManager()
        .createNativeQuery(SEEN_TO)
        .setParameter("now", now)
        .setParameter("id", event.id)
        .executeUpdate();
  }
}
