package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.Status;
import jakarta.transaction.TransactionalException;
import jakarta.transaction.UserTransaction;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.persistence.AuditLog;

/**
 * U1 (plan PI6, A7): the writer only joins the transaction of the change it records. Called with
 * none it refuses and writes nothing, so an entry can never commit on its own.
 */
@QuarkusTest
class AuditLogTest {
  @Inject AgroalDataSource source;
  @Inject AuditLog log;
  @Inject UserTransaction transaction;

  private Caller owner() throws Exception {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "audit-log-" + UUID.randomUUID());
      return new Caller(AuditRows.owner(c, tenant), tenant, Role.OWNER);
    }
  }

  /** Runs work in a transaction that commits, or rolls back if the work throws. */
  private void inATransaction(Runnable work) throws Exception {
    transaction.begin();
    try {
      work.run();
    } catch (RuntimeException | Error e) {
      transaction.rollback();
      throw e;
    }
    transaction.commit();
  }

  private long entries(long tenant) throws Exception {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant).size();
    }
  }

  @Test
  void recordingWithNoTransactionIsRefusedAndWritesNothing() throws Exception {
    Caller caller = owner();
    var change = new Audit.Change(Audit.Field.CUTOFF, "16:00", "15:00");
    assertThrows(
        TransactionalException.class,
        () ->
            log.record(
                caller,
                Instant.now(),
                Audit.Action.SETTINGS_CHANGED,
                Audit.Target.business(),
                List.of(change)));
    assertThrows(
        TransactionalException.class,
        () ->
            log.recordIfChanged(
                caller,
                Instant.now(),
                Audit.Action.SETTINGS_CHANGED,
                Audit.Target.business(),
                List.of(change)));
    assertEquals(0, entries(caller.tenantId()));
  }

  @Test
  void anActionWithATargetOfAnotherKindIsRefusedAndWritesNothing() throws Exception {
    Caller caller = owner();
    transaction.begin();
    try {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              log.record(
                  caller,
                  Instant.now(),
                  Audit.Action.PRODUCT_UPDATED,
                  Audit.Target.business(),
                  List.of()));
      // The refusal also rolls back the change it would have recorded.
      assertEquals(Status.STATUS_MARKED_ROLLBACK, transaction.getStatus());
    } finally {
      transaction.rollback();
    }
    assertEquals(0, entries(caller.tenantId()));
  }

  @Test
  void inTheTransactionOfAChangeAnEntryIsWrittenWithItsChanges() throws Exception {
    Caller caller = owner();
    inATransaction(
        () -> {
          log.record(
              caller,
              Instant.parse("2026-12-23T08:00:00Z"),
              Audit.Action.SETTINGS_CHANGED,
              Audit.Target.business(),
              List.of(new Audit.Change(Audit.Field.CUTOFF, "16:00", "15:00")));
          log.recordIfChanged(
              caller,
              Instant.parse("2026-12-23T08:00:00Z"),
              Audit.Action.ORDER_WINDOW_CHANGED,
              Audit.Target.business(),
              List.of());
        });
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, caller.tenantId());
      assertEquals("settings_changed", entry.get("action"));
      assertEquals(caller.userId(), AuditRows.id(entry, "actor_user_id"));
      assertEquals(List.of("cutoff 16:00 -> 15:00"), AuditRows.changes(c, TestSql.id(entry)));
    }
  }
}
