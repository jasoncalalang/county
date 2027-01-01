package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OnlineRecords.Connection;
import ph.com.ridgewell.county.domain.OnlineRecords.ConnectionState;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.PayMongoClient.Webhook;
import ph.com.ridgewell.county.persistence.SecretBox.Purpose;

/**
 * Reads a business's {@link PaymentConnection}, and stores and ends it under the business, for
 * writing (ADR 0027, 12), as a save of the settings is. Nothing here calls PayMongo.
 */
@ApplicationScoped
public class OnlineConnectionStore {
  @Inject AuditLog auditLog;
  @Inject SecretBox box;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** A PayMongo account as it was connected: its key, and the endpoint registered with it. */
  record Account(String hook, Mode mode, Secret key, Webhook endpoint) {}

  /** The account a business can be paid into: it is not ended, and nothing of it is lost. */
  record Current(long id, Mode mode, Secret key) {}

  /** What an event is checked with; no secret when it is lost. */
  record Endpoint(long id, Mode mode, Optional<Secret> secret) {}

  private record Secrets(Secret key, Secret webhook) {}

  @Transactional
  Connection status(Caller caller) {
    return PaymentConnection.current(caller.tenantId())
        .map(this::connection)
        .orElseGet(this::none);
  }

  /** In the transaction of who asks, or in one of its own. */
  @Transactional
  Optional<Current> current(long tenantId) {
    return PaymentConnection.current(tenantId)
        .flatMap(
            stored ->
                opened(stored)
                    .map(secrets -> new Current(stored.id, mode(stored), secrets.key())));
  }

  /** Whether money moves in the account of a connection, also once it has ended. */
  Mode mode(long id) {
    return mode(PaymentConnection.<PaymentConnection>findById(id));
  }

  /** Where the events with this hook are for, also once the connection has ended. */
  @Transactional
  Optional<Endpoint> endpoint(String hook) {
    if (!hook.matches("[A-Za-z0-9_-]{22}")) return Optional.empty();
    return PaymentConnection.byHook(hook)
        .map(
            stored ->
                new Endpoint(
                    stored.id,
                    mode(stored),
                    box.open(stored.webhookSealed, stored.place(Purpose.WEBHOOK))));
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
    record(
        caller,
        now,
        Audit.Action.ONLINE_PAYMENTS_CONNECTED,
        AuditChanges.onlinePayments(before.orElse(null), account.mode()));
    return connection(connection);
  }

  /** Ends the account there is and records it; with none there is nothing to record. */
  @Transactional
  Connection disconnected(Caller caller) {
    tenants.locked(caller);
    var now = Times.now(clock);
    ended(caller, now)
        .ifPresent(
            before ->
                record(
                    caller,
                    now,
                    Audit.Action.ONLINE_PAYMENTS_DISCONNECTED,
                    AuditChanges.onlinePayments(before, null)));
    return none();
  }

  private void record(Caller caller, Instant now, Audit.Action action, List<Audit.Change> changes) {
    auditLog.record(caller, now, action, Audit.Target.business(), changes);
  }

  /** Ends the connection there is, if any, and erases its key; the mode it had. */
  private static Optional<Mode> ended(Caller caller, Instant now) {
    var current = PaymentConnection.current(caller.tenantId());
    current.ifPresent(
        connection -> {
          connection.endedAt = now;
          connection.keySealed = null;
          // Before the next is stored: a business has one that is not ended, at every moment.
          PaymentConnection.flush();
        });
    return current.map(OnlineConnectionStore::mode);
  }

  private PaymentConnection stored(Caller caller, Account account, Instant now) {
    var connection = new PaymentConnection();
    connection.tenantId = caller.tenantId();
    connection.hook = account.hook();
    connection.live = account.mode() == Mode.LIVE;
    connection.keySealed = box.seal(account.key(), connection.place(Purpose.KEY));
    connection.webhookSealed =
        box.seal(account.endpoint().secret(), connection.place(Purpose.WEBHOOK));
    connection.providerWebhookId = account.endpoint().id();
    connection.connectedAt = now;
    connection.persistAndFlush();
    return connection;
  }

  private Connection none() {
    return new Connection(box.available(), ConnectionState.NONE, null);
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
    return box.open(stored.keySealed, stored.place(Purpose.KEY))
        .flatMap(
            key ->
                box.open(stored.webhookSealed, stored.place(Purpose.WEBHOOK))
                    .map(webhook -> new Secrets(key, webhook)));
  }

  private static Mode mode(PaymentConnection stored) {
    return stored.live ? Mode.LIVE : Mode.TEST;
  }
}
