package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.persistence.Boxes;
import ph.com.ridgewell.county.persistence.OnlineLog;
import ph.com.ridgewell.county.persistence.SecretBox;
import ph.com.ridgewell.county.persistence.SecretBox.Place;
import ph.com.ridgewell.county.persistence.SecretBox.Purpose;
import ph.com.ridgewell.county.persistence.SecretRotation;

/** A deployment whose sealing key was changed (plan PI17, A-S2). */
@QuarkusTest
@TestProfile(SecretRotationTest.ChangedKey.class)
class SecretRotationTest {
  private static final String CURRENT = Boxes.key();
  private static final String PREVIOUS = Boxes.key();

  public static class ChangedKey implements QuarkusTestProfile {
    @Override
    public boolean disableGlobalTestResources() {
      return true;
    }

    @Override
    public List<TestResourceEntry> testResources() {
      return List.of(
          new TestResourceEntry(
              FakePayMongo.class,
              Map.of(
                  "county.secrets-key", CURRENT, "county.secrets-key-previous", PREVIOUS)));
    }
  }

  private static final Secret KEY = new Secret(OnlineApi.testKey('k'));
  private static final Secret WEBHOOK = new Secret("whsk_" + "w".repeat(24));

  /** What a run said it did. Other classes leave values behind, under keys this one does not have. */
  private record Said(int sealed, int notOpened) {}

  private static final Pattern LINE =
      Pattern.compile(
          "INFO Online payments: (\\d+) stored secrets were sealed again under the current key,"
              + " (\\d+) did not open");

  @Inject AgroalDataSource source;
  @Inject SecretRotation rotation;

  private Said start() {
    try (var log = new CapturedLog(OnlineLog.class)) {
      rotation.atStart(null);
      assertEquals(1, log.lines().size(), log.lines().toString());
      var line = LINE.matcher(log.lines().getFirst());
      assertTrue(line.matches(), log.lines().getFirst());
      return new Said(Integer.parseInt(line.group(1)), Integer.parseInt(line.group(2)));
    }
  }

  private static String hook(char letter) {
    return String.valueOf(letter).repeat(22);
  }

  /** Stores a connection sealed under this key, ended or not, with a hook of its own. */
  private static void stored(Connection c, SecretBox box, long tenant, String hook, boolean ended)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO payment_connection(tenant_id,hook,live,key_sealed,webhook_sealed,"
            + "provider_webhook_id,connected_at,ended_at) VALUES (?,?,false,?,?,'hook_rotated',now(),"
            + "?::timestamptz)",
        tenant,
        hook,
        ended ? null : box.seal(KEY, new Place(tenant, hook, Purpose.KEY)),
        box.seal(WEBHOOK, new Place(tenant, hook, Purpose.WEBHOOK)),
        ended ? "2027-01-01T00:00:00Z" : null);
  }

  private List<Map<String, Object>> connections(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.connections(c, tenant);
    }
  }

  @Test
  void whatIsSealedUnderThePreviousKeyIsSealedUnderTheCurrentOneAndTheRestIsLeftAndCounted()
      throws SQLException {
    var before = start();
    assertEquals(0, before.sealed());
    long changed;
    long lost;
    long fresh;
    try (Connection c = source.getConnection()) {
      changed = TestOwners.createBusiness(c, "rotation-changed");
      lost = TestOwners.createBusiness(c, "rotation-lost");
      fresh = TestOwners.createBusiness(c, "rotation-fresh");
      stored(c, Boxes.of(PREVIOUS), changed, hook('a'), true);
      stored(c, Boxes.of(PREVIOUS), changed, hook('b'), false);
      stored(c, Boxes.of(Boxes.key()), lost, hook('c'), false);
      stored(c, Boxes.of(CURRENT), fresh, hook('d'), false);
    }
    var ofLost = connections(lost);
    var ofFresh = connections(fresh);

    // One value of the ended connection, whose key is erased, and two of the one in use.
    assertEquals(new Said(3, before.notOpened() + 2), start());

    // The previous key is gone: the current one alone opens them.
    var now = Boxes.of(CURRENT);
    var ofChanged = connections(changed);
    assertEquals(2, ofChanged.size());
    for (var row : ofChanged) {
      String hook = (String) row.get("hook");
      assertEquals(
          Optional.of(WEBHOOK),
          now.open(
              (String) row.get("webhook_sealed"), new Place(changed, hook, Purpose.WEBHOOK)));
    }
    assertNull(ofChanged.getFirst().get("key_sealed"));
    assertEquals(
        Optional.of(KEY),
        now.open(
            (String) ofChanged.getLast().get("key_sealed"),
            new Place(changed, hook('b'), Purpose.KEY)));
    assertEquals(ofLost, connections(lost));
    assertEquals(ofFresh, connections(fresh));

    assertEquals(new Said(0, before.notOpened() + 2), start());
    assertEquals(ofChanged, connections(changed));
  }

  /** The pod before may end the connection as this one starts: the erased key does not come back. */
  @Test
  void aConnectionEndedWhileTheStartWaitsForTheBusinessKeepsNoKey() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "rotation-ended");
      stored(c, Boxes.of(PREVIOUS), tenant, hook('e'), false);
    }
    String sealed = (String) connections(tenant).getFirst().get("webhook_sealed");
    var said =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
              TestSql.execute(
                  holder,
                  "UPDATE payment_connection SET key_sealed = NULL, ended_at = now() WHERE tenant_id"
                      + " = ?",
                  tenant);
            },
            true,
            this::start);
    assertEquals(1, said.sealed());
    var row = connections(tenant).getFirst();
    assertNull(row.get("key_sealed"));
    assertNotEquals(sealed, row.get("webhook_sealed"));
  }
}
