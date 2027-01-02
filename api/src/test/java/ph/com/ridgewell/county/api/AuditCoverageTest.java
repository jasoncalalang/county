package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ContractOperations.Operation;
import ph.com.ridgewell.county.domain.Audit;

/**
 * G1 (plan PI6, A8): no mutation ships without saying whether it is in the audit log. The walk
 * reads the committed contract, so a new operation fails the build until {@link AuditTable} has
 * its row.
 */
@QuarkusTest
class AuditCoverageTest {
  private static Set<String> mutations() {
    Set<String> found = new TreeSet<>();
    for (Operation operation : ContractOperations.all())
      if (!operation.verb().equals("get")) found.add(operation.key());
    return found;
  }

  @Test
  void everyMutationOfTheContractHasExactlyOneRow() {
    Set<String> rows = new TreeSet<>(AuditTable.RECORDED.keySet());
    rows.addAll(AuditTable.NOT_RECORDED.keySet());
    assertEquals(mutations(), rows);
    Set<String> both = new TreeSet<>(AuditTable.RECORDED.keySet());
    both.retainAll(AuditTable.NOT_RECORDED.keySet());
    assertEquals(Set.of(), both);
  }

  @Test
  void theMutationsNotRecordedAreRecordedElsewhereButForAMembersOwnAndTheOneThatMakesTheBusiness() {
    assertEquals(81, mutations().size());
    assertEquals(57, AuditTable.RECORDED.size());
    var reasons = AuditTable.NOT_RECORDED.values();
    assertEquals(4, reasons.stream().filter(AuditTable.ORDER_HISTORY::equals).count());
    assertEquals(3, reasons.stream().filter(AuditTable.DELIVERY_REPORT::equals).count());
    assertEquals(7, reasons.stream().filter(AuditTable.STOCK_MOVEMENT::equals).count());
    assertEquals(1, reasons.stream().filter(AuditTable.PRODUCTION_RUN::equals).count());
    assertEquals(1, reasons.stream().filter(AuditTable.PURCHASE_RECEIPT::equals).count());
    assertEquals(5, reasons.stream().filter(AuditTable.PAYMENT_LEDGER::equals).count());
    assertEquals(1, reasons.stream().filter(AuditTable.OWN_MARK::equals).count());
    assertEquals(1, reasons.stream().filter(AuditTable.OWN_PREFERENCE::equals).count());
    assertEquals(
        List.of("POST tenants"),
        AuditTable.NOT_RECORDED.entrySet().stream()
            .filter(
                row ->
                    !row.getValue().equals(AuditTable.ORDER_HISTORY)
                        && !row.getValue().equals(AuditTable.DELIVERY_REPORT)
                        && !row.getValue().equals(AuditTable.STOCK_MOVEMENT)
                        && !row.getValue().equals(AuditTable.PRODUCTION_RUN)
                        && !row.getValue().equals(AuditTable.PURCHASE_RECEIPT)
                        && !row.getValue().equals(AuditTable.PAYMENT_LEDGER)
                        && !row.getValue().equals(AuditTable.OWN_MARK)
                        && !row.getValue().equals(AuditTable.OWN_PREFERENCE))
            .map(java.util.Map.Entry::getKey)
            .toList());
  }

  @Test
  void everyActionIsWrittenByAnOperationOfTheTable() {
    Set<Audit.Action> written = EnumSet.noneOf(Audit.Action.class);
    AuditTable.RECORDED.values().forEach(written::addAll);
    assertEquals(EnumSet.allOf(Audit.Action.class), written);
  }
}
