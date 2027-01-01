package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;

/** Makes of something that happened the emails that are to go of it (ADR 0028). */
@ApplicationScoped
public class EmailFanOut {
  private static final String OLDEST =
      "select id from notification where dispatched_at is null order by id limit 1";

  private static final String SEEN_TO =
      "update notification set dispatched_at = :now where id = :id";

  @Inject Clock clock;

  /** Sees to the oldest event that nobody saw to, and says whether there was one. */
  @Transactional
  boolean next() {
    var oldest =
        Notification.getEntityManager()
            .createNativeQuery(OLDEST, Long.class)
            .getResultStream()
            .findFirst();
    if (oldest.isEmpty()) return false;
    Notification.getEntityManager()
        .createNativeQuery(SEEN_TO)
        .setParameter("now", Times.now(clock))
        .setParameter("id", oldest.get())
        .executeUpdate();
    return true;
  }
}
