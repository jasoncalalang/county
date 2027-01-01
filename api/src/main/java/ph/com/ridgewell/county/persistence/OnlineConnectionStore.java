package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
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

  @Transactional
  Connection status(Caller caller) {
    return PaymentConnection.current(caller.tenantId())
        .map(this::connection)
        .orElseGet(() -> new Connection(box.available(), ConnectionState.NONE, null));
  }

  /** Keeps the account, its two secrets sealed, and records that it was connected. */
  @Transactional
  Connection connected(Caller caller, Account account) {
    tenants.locked(caller);
    var now = Times.now(clock);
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
    auditLog.record(
        caller,
        now,
        Audit.Action.ONLINE_PAYMENTS_CONNECTED,
        Audit.Target.business(),
        AuditChanges.onlinePayments(null, account.mode()));
    return connection(connection);
  }

  private Connection connection(PaymentConnection stored) {
    return new Connection(box.available(), state(stored), stored.connectedAt);
  }

  private ConnectionState state(PaymentConnection stored) {
    boolean opens =
        box.open(stored.keySealed, place(stored, Purpose.KEY)).isPresent()
            && box.open(stored.webhookSealed, place(stored, Purpose.WEBHOOK)).isPresent();
    return opens ? ConnectionState.of(mode(stored)) : ConnectionState.UNREADABLE;
  }

  private static Mode mode(PaymentConnection stored) {
    return stored.live ? Mode.LIVE : Mode.TEST;
  }

  private static Place place(PaymentConnection stored, Purpose purpose) {
    return new Place(stored.tenantId, stored.hook, purpose);
  }
}
