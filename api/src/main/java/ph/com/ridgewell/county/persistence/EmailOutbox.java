package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import ph.com.ridgewell.county.domain.NotificationLetters;
import ph.com.ridgewell.county.domain.NotificationLetters.Letter;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.domain.NotificationRules.EmailState;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;
import ph.com.ridgewell.county.domain.Wire;

/** The short transactions around the sending of an email, which has none of its own (ADR 0028). */
@ApplicationScoped
public class EmailOutbox {
  /** The order and the quote are of the notification's own business. */
  private static final String HAPPENED =
      "select n.kind, o.number, o.deliveryDate, o.id, q.number, q.id from Notification n"
          + " left join SalesOrder o on o.tenantId = n.tenantId and o.id = n.orderId"
          + " left join Quote q on q.tenantId = n.tenantId and q.id = n.quoteId"
          + " where n.tenantId = :tenant and n.id = :id";

  @Inject PublicAddress site;
  @Inject Clock clock;

  /** What is to be sent, and to whom. */
  record Message(String to, Letter letter) {}

  /** An email that was due, and what is to be sent of it: nothing if it is not to go any more. */
  record Taken(long id, Optional<Message> message) {}

  /**
   * Takes the email that waits longest, if one is due. Who it is for is asked again, since it may
   * have waited: it is closed if they are not to get it, and else its sending has begun.
   */
  @Transactional
  Optional<Taken> claim() {
    var now = Times.now(clock);
    return EmailDelivery.<EmailDelivery>find(
            "state = ?1 and notBefore <= ?2 order by notBefore, id",
            EmailState.PENDING.wire(),
            now)
        .firstResultOptional()
        .map(
            delivery -> {
              var message =
                  addressOf(delivery).map(address -> new Message(address, letter(delivery)));
              if (message.isPresent()) delivery.begin(now);
              else delivery.close(EmailState.SKIPPED, now);
              return new Taken(delivery.id, message);
            });
  }

  /** Where the email goes, if its member still wants it and has an address it can go to. */
  private static Optional<String> addressOf(EmailDelivery delivery) {
    if (!NotificationSetting.wantsEmail(delivery.tenantId, delivery.userId))
      return Optional.empty();
    AppUser member = AppUser.findById(delivery.userId);
    return Optional.ofNullable(member.email).filter(NotificationRules::mailable);
  }

  /** The mail server took it. */
  @Transactional
  void sent(long id) {
    EmailDelivery.<EmailDelivery>findById(id).close(EmailState.SENT, Times.now(clock));
  }

  private Letter letter(EmailDelivery delivery) {
    var row =
        Notification.getEntityManager()
            .createQuery(HAPPENED, Object[].class)
            .setParameter("tenant", delivery.tenantId)
            .setParameter("id", delivery.notificationId)
            .getSingleResult();
    boolean answered = row[5] != null;
    return NotificationLetters.letter(
        Wire.parse(Kind.class, (String) row[0]),
        (Long) row[answered ? 4 : 1],
        (LocalDate) row[2],
        (Long) row[answered ? 5 : 3],
        site.of(""));
  }
}
