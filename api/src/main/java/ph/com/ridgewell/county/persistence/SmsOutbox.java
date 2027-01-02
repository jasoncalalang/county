package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.ResellerStatus;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsDue;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.Kind;
import ph.com.ridgewell.county.domain.SmsRules.State;
import ph.com.ridgewell.county.domain.SmsText;
import ph.com.ridgewell.county.domain.Wire;
import ph.com.ridgewell.county.semaphore.SemaphoreClient;

/** The short transactions around the sending of a text, which has none of its own (ADR 0028). */
@ApplicationScoped
public class SmsOutbox {
  /**
   * The business whose last turn is longest ago is first, and before it one that never had any: by
   * what waits alone, the same ones with many texts would be first until they have none left.
   */
  private static final String WAITING =
      "select m.tenantId from SmsMessage m where m.state = :pending and m.notBefore <= :now"
          + " group by m.tenantId order by"
          + " (select max(t.claimedAt) from SmsMessage t where t.tenantId = m.tenantId) nulls first,"
          + " min(m.notBefore), m.tenantId";

  /** One that another round has in hand is left to it: nobody waits. */
  private static final String DUE =
      """
      select * from sms_message
      where tenant_id = :tenant and state = :pending and not_before <= :now
      order by not_before, id limit 1
      for update skip locked
      """;

  private static final String EARLIER_THAT_DAY =
      "tenantId = ?1 and resellerId = ?2 and id < ?3 and at >= ?4 and at < ?5";

  @Inject Clock clock;
  @Inject SmsConnectionStore connections;

  /** What is to be sent, to what number, with whose key and as whom. */
  record Text(Secret key, String senderName, String number, String words) {}

  /** A text that was due, and what is to be sent of it: nothing if it is not to go any more. */
  record Taken(long id, Optional<Text> text) {}

  /** The businesses with a text that is due, as many as one round can see to. */
  @Transactional
  List<Long> waiting() {
    return SmsMessage.getEntityManager()
        .createQuery(WAITING, Long.class)
        .setParameter("pending", State.PENDING.wire())
        .setParameter("now", Times.now(clock))
        .setMaxResults(SmsRules.SEEN_TO_A_ROUND)
        .getResultList();
  }

  /**
   * Takes the text of a business that waits longest, if one is due and this is an hour in which a
   * text goes: what was due in the day and no round saw to is as late at night as what is made then.
   * It may have waited, so how things stand is asked again: it is closed with the reason if it is not
   * to go, and else its sending has begun.
   */
  @Transactional
  Optional<Taken> claim(long tenantId) {
    var now = Times.now(clock);
    if (!SmsRules.open(now)) return Optional.empty();
    return next(tenantId, now).map(message -> new Taken(message.id, begun(message, now)));
  }

  private static Optional<SmsMessage> next(long tenantId, Instant now) {
    List<?> rows =
        SmsMessage.getEntityManager()
            .createNativeQuery(DUE, SmsMessage.class)
            .setParameter("tenant", tenantId)
            .setParameter("pending", State.PENDING.wire())
            .setParameter("now", now)
            .getResultList();
    return rows.stream().map(SmsMessage.class::cast).findFirst();
  }

  private Optional<Text> begun(SmsMessage message, Instant now) {
    var account = connections.account(message.tenantId);
    var due = due(message, account.isPresent());
    var against = due.whyNot(now);
    if (against.isPresent()) {
      message.skip(against.get(), now);
      return Optional.empty();
    }
    message.begin(now);
    return account.map(
        of -> new Text(of.key(), of.senderName(), due.number().orElseThrow(), due.words()));
  }

  private static SmsDue due(SmsMessage message, boolean connected) {
    var kind = Wire.parse(Kind.class, message.kind);
    Reseller reseller = Reseller.findById(message.resellerId);
    SalesOrder order = SalesOrder.findById(message.orderId);
    return new SmsDue(
        kind,
        message.at,
        reseller.sms,
        reseller.currentStatus() == ResellerStatus.BLOCKED,
        connected,
        order.currentStatus(),
        earlierThatDay(message),
        SmsRules.number(reseller.mobile),
        words(kind, order));
  }

  private static long earlierThatDay(SmsMessage message) {
    var day = message.at.atZone(Manila.ZONE).toLocalDate();
    return SmsMessage.count(
        EARLIER_THAT_DAY,
        message.tenantId,
        message.resellerId,
        message.id,
        day.atStartOfDay(Manila.ZONE).toInstant(),
        day.plusDays(1).atStartOfDay(Manila.ZONE).toInstant());
  }

  private static String words(Kind kind, SalesOrder order) {
    Business business = Business.findById(order.tenantId);
    return switch (kind) {
      case CONFIRMED ->
          SmsText.confirmed(business.name, order.number, order.deliveryDate, order.total);
      case CANCELLED -> SmsText.cancelled(business.name, order.number);
    };
  }

  /** Keeps what became of a text. Whatever it was, the text is not sent again. */
  @Transactional
  void record(long id, SemaphoreClient.Outcome outcome) {
    SmsMessage.<SmsMessage>findById(id).end(outcome.state(), outcome.ref());
  }
}
