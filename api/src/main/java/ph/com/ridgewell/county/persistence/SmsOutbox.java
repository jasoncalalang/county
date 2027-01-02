package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.Kind;
import ph.com.ridgewell.county.domain.SmsRules.State;
import ph.com.ridgewell.county.domain.SmsText;
import ph.com.ridgewell.county.domain.Wire;

/** The short transactions around the sending of a text, which has none of its own (ADR 0028). */
@ApplicationScoped
public class SmsOutbox {
  private static final String DUE =
      """
      select * from sms_message
      where state = :pending and not_before <= :now
      order by not_before, id limit 1
      """;

  @Inject Clock clock;
  @Inject SmsConnectionStore connections;

  /** What is to be sent, to what number, with whose key and as whom. */
  record Text(Secret key, String senderName, String number, String words) {}

  /** A text whose sending has begun. */
  record Taken(long id, Text text) {}

  /**
   * Takes the text that waits longest, if one is due and this is an hour in which a text goes: what
   * was due in the day and no round saw to is as late at night as what is made then.
   */
  @Transactional
  Optional<Taken> claim() {
    var now = Times.now(clock);
    if (!SmsRules.open(now)) return Optional.empty();
    return due(now)
        .map(
            message -> {
              var text = text(message);
              message.begin(now);
              return new Taken(message.id, text);
            });
  }

  private static Optional<SmsMessage> due(Instant now) {
    List<?> rows =
        SmsMessage.getEntityManager()
            .createNativeQuery(DUE, SmsMessage.class)
            .setParameter("pending", State.PENDING.wire())
            .setParameter("now", now)
            .getResultList();
    return rows.stream().map(SmsMessage.class::cast).findFirst();
  }

  private Text text(SmsMessage message) {
    var account = connections.account(message.tenantId).orElseThrow();
    Reseller reseller = Reseller.findById(message.resellerId);
    return new Text(
        account.key(),
        account.senderName(),
        SmsRules.number(reseller.mobile).orElseThrow(),
        words(message));
  }

  private static String words(SmsMessage message) {
    SalesOrder order = SalesOrder.findById(message.orderId);
    Business business = Business.findById(message.tenantId);
    return switch (Wire.parse(Kind.class, message.kind)) {
      case CONFIRMED ->
          SmsText.confirmed(business.name, order.number, order.deliveryDate, order.total);
      case CANCELLED -> SmsText.cancelled(business.name, order.number);
    };
  }

  /** Semaphore took it, and calls it this. */
  @Transactional
  void sent(long id, String ref) {
    SmsMessage.<SmsMessage>findById(id).sent(ref);
  }
}
