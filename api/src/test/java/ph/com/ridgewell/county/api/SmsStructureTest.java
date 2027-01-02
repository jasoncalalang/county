package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import jakarta.transaction.Transactional;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRecords;
import ph.com.ridgewell.county.persistence.DispatchTimer;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;
import ph.com.ridgewell.county.semaphore.SemaphoreClient;

/** Who calls Semaphore, and where its key may be (plan PI19, C-X1, T13 and T20). */
class SmsStructureTest {
  /** A lock or a connection of the pool would be held for as long as Semaphore takes. */
  @Test
  void noClassThatCallsSemaphoreHasATransactionNorWhatRunsTheRounds() throws Exception {
    OnlineStructureTest.noneHasATransaction(SemaphoreClient.class, "SmsConnections", "SmsRound");
    for (Class<?> above : List.of(SemaphoreClient.class, DispatchTimer.class))
      assertEquals(
          List.of(),
          Stream.concat(Stream.of(above), Arrays.stream(above.getDeclaredMethods()))
              .filter(each -> each.isAnnotationPresent(Transactional.class))
              .toList(),
          above.getSimpleName());
  }

  @Test
  void noAnswerOfTextsHasAPlaceForAKeyOrANumber() {
    for (Class<?> holder : List.of(SmsRecords.class, SmsViews.class)) {
      var parts =
          Arrays.stream(holder.getDeclaredClasses())
              .filter(Class::isRecord)
              .flatMap(record -> Arrays.stream(record.getRecordComponents()))
              .toList();
      assertFalse(parts.isEmpty(), holder.getSimpleName());
      assertEquals(
          List.of(),
          parts.stream()
              .filter(
                  part ->
                      part.getType() == Secret.class
                          || part.getName().matches("(?i).*(key|secret|mobile|text|words).*")
                          || part.getName().equals("number"))
              .toList(),
          holder.getSimpleName());
    }
  }

  @Test
  void whatWasTypedPrintsNoKey() {
    var typed = new SmsInputs.SemaphoreAccount(new Secret(FakeSemaphore.key('p')), "ROSA");
    assertEquals("SemaphoreAccount[apiKey=[secret], senderName=ROSA]", typed.toString());
  }
}
