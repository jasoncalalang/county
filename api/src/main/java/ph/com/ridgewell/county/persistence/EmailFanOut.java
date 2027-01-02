package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.mail.Mailbox;

/** Makes of something that happened the emails that are to go of it (ADR 0028). */
@ApplicationScoped
public class EmailFanOut {
  /** One that another round has in hand is left to it: nobody waits. */
  private static final String OLDEST =
      "select * from notification where dispatched_at is null order by id limit 1"
          + " for update skip locked";

  private static final String EARLIER_THAT_DAY =
      "tenantId = ?1 and resellerId = ?2 and id < ?3 and at >= ?4 and at < ?5";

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
    List<?> rows =
        Notification.getEntityManager()
            .createNativeQuery(OLDEST, Notification.class)
            .getResultList();
    return rows.stream().map(Notification.class::cast).findFirst();
  }

  private void seeTo(Notification event, Instant now) {
    if (mailbox.available()
        && NotificationRules.worthEmail(event.at, now)
        && withinTheDaysLimit(event))
      for (long user : NotificationSetting.wantEmail(event.tenantId))
        EmailDelivery.of(event, user, now).persist();
    Notification.getEntityManager()
        .createNativeQuery(SEEN_TO)
        .setParameter("now", now)
        .setParameter("id", event.id)
        .executeUpdate();
  }

  /** Whether few enough events of the same reseller came before it in its day. */
  private static boolean withinTheDaysLimit(Notification event) {
    var day = event.at.atZone(Manila.ZONE).toLocalDate();
    long earlier =
        Notification.count(
            EARLIER_THAT_DAY,
            event.tenantId,
            event.resellerId,
            event.id,
            day.atStartOfDay(Manila.ZONE).toInstant(),
            day.plusDays(1).atStartOfDay(Manila.ZONE).toInstant());
    return earlier < NotificationRules.EMAIL_EVENTS_A_DAY;
  }
}
