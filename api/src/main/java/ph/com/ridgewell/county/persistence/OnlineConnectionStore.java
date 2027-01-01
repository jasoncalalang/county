package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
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
        .orElseGet(this::none);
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

  /** The businesses with a value that the current key did not seal. */
  @Transactional
  List<Long> sealedUnderAnotherKey() {
    return PaymentConnection.<PaymentConnection>listAll().stream()
        .filter(stored -> Arrays.stream(Purpose.values()).anyMatch(each -> isOfAnotherKey(stored, each)))
        .map(stored -> stored.tenantId)
        .distinct()
        .toList();
  }

  /** How many values of a business were sealed again, and how many no key opens. */
  record SealedAgain(int sealed, int notOpened) {}

  /** Seals what another key sealed under the current one, and leaves what does not open as it is. */
  @Transactional
  SealedAgain sealAgain(long tenantId) {
    Business.findById(tenantId, LockModeType.PESSIMISTIC_WRITE);
    int sealed = 0;
    int notOpened = 0;
    for (var stored : PaymentConnection.all(tenantId))
      for (var purpose : Purpose.values()) {
        if (!isOfAnotherKey(stored, purpose)) continue;
        var place = place(stored, purpose);
        var secret = box.open(stored.sealed(purpose), place);
        if (secret.isPresent()) {
          stored.sealed(purpose, box.seal(secret.get(), place));
          sealed++;
        } else notOpened++;
      }
    return new SealedAgain(sealed, notOpened);
  }

  private boolean isOfAnotherKey(PaymentConnection stored, Purpose purpose) {
    String value = stored.sealed(purpose);
    return value != null && !box.isCurrent(value);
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
    connection.keySealed = box.seal(account.key(), place(connection, Purpose.KEY));
    connection.webhookSealed =
        box.seal(account.endpoint().secret(), place(connection, Purpose.WEBHOOK));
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
