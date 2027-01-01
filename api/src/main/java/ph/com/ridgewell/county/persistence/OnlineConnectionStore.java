package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OnlineRecords.Connection;
import ph.com.ridgewell.county.domain.OnlineRecords.ConnectionState;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.PayMongoClient.Webhook;
import ph.com.ridgewell.county.persistence.SecretBox.Place;
import ph.com.ridgewell.county.persistence.SecretBox.Purpose;

/**
 * The one writer of a business's {@link PaymentConnection} rows, under the business, for writing
 * (ADR 0027, 12), as a save of the settings is. Nothing here calls PayMongo.
 */
@ApplicationScoped
public class OnlineConnectionStore {
  @Inject AuditLog auditLog;
  @Inject SecretBox box;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** A PayMongo account as it was connected: its key, and the endpoint registered with it. */
  record Account(String hook, Mode mode, Secret key, Webhook endpoint) {}

  private record Secrets(Secret key, Secret webhook) {}

  @Transactional
  Connection status(Caller caller) {
    return PaymentConnection.current(caller.tenantId())
        .map(this::connection)
        .orElseGet(() -> new Connection(box.available(), ConnectionState.NONE, null));
  }

  /** The connection this very key made, when nothing of it is lost. */
  @Transactional
  Optional<Connection> of(Caller caller, Secret key) {
    return PaymentConnection.current(caller.tenantId())
        .filter(stored -> opened(stored).map(Secrets::key).equals(Optional.of(key)))
        .map(this::connection);
  }

  /**
   * Keeps the account, its two secrets sealed, in the place of the one before, if any, and records
   * it.
   */
  @Transactional
  Connection connected(Caller caller, Account account) {
    tenants.locked(caller);
    var now = Times.now(clock);
    var before = ended(caller, now);
    var connection = stored(caller, account, now);
    auditLog.record(
        caller,
        now,
        Audit.Action.ONLINE_PAYMENTS_CONNECTED,
        Audit.Target.business(),
        AuditChanges.onlinePayments(before, account.mode()));
    return connection(connection);
  }

  /** Ends the connection there is and erases its key; the mode it had, or null. */
  private static Mode ended(Caller caller, Instant now) {
    var current = PaymentConnection.current(caller.tenantId());
    if (current.isEmpty()) return null;
    current.get().endedAt = now;
    current.get().keySealed = null;
    // Before the next is stored: a business has one that is not ended, at every moment.
    PaymentConnection.flush();
    return mode(current.get());
  }

  private PaymentConnection stored(Caller caller, Account account, Instant now) {
    var connection = new PaymentConnection();
    connection.tenantId = caller.tenantId();
    connection.hook = account.hook();
    connection.live = account.mode() == Mode.LIVE;
    connection.keySealed = box.seal(account.key(), place(connection, Purpose.KEY));
    connection.webhookSealed =
        box.seal(account.endpoint().secret(), place(connection, Purpose.WEBHOOK));
    connection.providerWebhookId = account.endpoint().id();
    connection.connectedAt = now;
    connection.persistAndFlush();
    return connection;
  }

  private Connection connection(PaymentConnection stored) {
    return new Connection(box.available(), state(stored), stored.connectedAt);
  }

  private ConnectionState state(PaymentConnection stored) {
    return opened(stored).isPresent()
        ? ConnectionState.of(mode(stored))
        : ConnectionState.UNREADABLE;
  }

  /** The two secrets of a connection that is not ended, or nothing when either does not open. */
  private Optional<Secrets> opened(PaymentConnection stored) {
    return box.open(stored.keySealed, place(stored, Purpose.KEY))
        .flatMap(
            key ->
                box.open(stored.webhookSealed, place(stored, Purpose.WEBHOOK))
                    .map(webhook -> new Secrets(key, webhook)));
  }

  private static Mode mode(PaymentConnection stored) {
    return stored.live ? Mode.LIVE : Mode.TEST;
  }

  private static Place place(PaymentConnection stored, Purpose purpose) {
    return new Place(stored.tenantId, stored.hook, purpose);
  }
}
