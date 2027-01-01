package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.Wire;

/** The contract names every state that the API can answer, and no other (plan PI17, 3.6). */
class OnlineViewsTest {
  @Test
  void theStatesInTheContractAreThoseOfTheRecords() throws Exception {
    assertEquals(
        wires(OnlineRecords.ConnectionState.values()), stated(OnlineViews.OnlinePayments.class));
    assertEquals(
        wires(OnlineRecords.OrderSessionState.values()), stated(OnlineViews.OrderSession.class));
  }

  private static List<String> wires(Wire... states) {
    return Arrays.stream(states).map(Wire::wire).toList();
  }

  private static List<String> stated(Class<? extends Record> view) throws Exception {
    return List.of(
        view.getDeclaredField("state").getAnnotation(Schema.class).enumeration());
  }
}
