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
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRecords.Connection;

/**
 * Reads a business's {@link SmsConnection}, and stores and ends it under the business, for writing, as a save
 * of the settings is. Nothing here calls Semaphore.
 */
@ApplicationScoped
public class SmsConnectionStore {
  @Inject AuditLog auditLog;
  @Inject SecretBox box;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** A Semaphore account: its key, and the sender name its texts carry, null for its own. */
  record Account(Secret key, String senderName) {}

  @Transactional
  Connection status(Caller caller) {
    return SmsConnection.current(caller.tenantId())
        .filter(stored -> opened(stored).isPresent())
        .map(this::connection)
        .orElseGet(this::none);
  }

  /**
   * The account a business can send texts with, in the transaction of who asks: not one whose key is
   * lost.
   */
  Optional<Account> account(long tenantId) {
    return SmsConnection.current(tenantId)
        .flatMap(stored -> opened(stored).map(key -> new Account(key, stored.senderName)));
  }

  /** The key of a connection that is not ended, or nothing when it does not open. */
  private Optional<Secret> opened(SmsConnection stored) {
    return box.open(stored.keySealed, stored.place());
  }

  /** Keeps the account, its key sealed, in the place of the one before, if any, and records it. */
  @Transactional
  Connection connected(Caller caller, Account account) {
    tenants.locked(caller);
    var now = Times.now(clock);
    String before = ended(caller, now).map(connection -> connection.senderName).orElse(null);
    var connection = stored(caller, account, now);
    record(caller, now, Audit.Action.SMS_CONNECTED, before, account.senderName());
    return connection(connection);
  }

  /** Ends the account there is and records it; with none there is nothing to record. */
  @Transactional
  Connection disconnected(Caller caller) {
    tenants.locked(caller);
    var now = Times.now(clock);
    ended(caller, now)
        .ifPresent(
            before -> record(caller, now, Audit.Action.SMS_DISCONNECTED, before.senderName, null));
    return none();
  }

  private void record(
      Caller caller, Instant now, Audit.Action action, String nameBefore, String nameAfter) {
    auditLog.record(
        caller,
        now,
        action,
        Audit.Target.business(),
        AuditChanges.smsSenderName(nameBefore, nameAfter));
  }

  /** Ends the connection there is, if any, and erases its key. */
  private static Optional<SmsConnection> ended(Caller caller, Instant now) {
    var current = SmsConnection.current(caller.tenantId());
    current.ifPresent(
        connection -> {
          connection.endedAt = now;
          connection.keySealed = null;
          // Before the next is stored: a business has one that is not ended, at every moment.
          SmsConnection.flush();
        });
    return current;
  }

  private SmsConnection stored(Caller caller, Account account, Instant now) {
    var connection = new SmsConnection();
    connection.tenantId = caller.tenantId();
    connection.ref = Tokens.random();
    connection.keySealed = box.seal(account.key(), connection.place());
    connection.senderName = account.senderName();
    connection.connectedAt = now;
    connection.persistAndFlush();
    return connection;
  }

  private Connection none() {
    return new Connection(box.available(), false, null, null);
  }

  private Connection connection(SmsConnection stored) {
    return new Connection(box.available(), true, stored.senderName, stored.connectedAt);
  }
}
