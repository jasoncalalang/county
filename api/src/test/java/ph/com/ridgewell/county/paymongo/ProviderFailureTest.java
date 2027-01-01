package ph.com.ridgewell.county.paymongo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.ProviderFailure.Kind;

/** What a failure of PayMongo's would put in a log, were one printed (plan PI17, A-X1, T9, T19). */
@QuarkusTest
class ProviderFailureTest {
  FakePayMongo payMongo;
  @Inject PayMongoClient client;

  @Test
  void aFailureSaysItsKindAndNothingOfTheKeyOrTheAnswer() {
    String key = "sk_test_" + "q".repeat(24);
    for (String body :
        new String[] {
          "{\"errors\":[{\"detail\":\"no such key " + key + " of Nenita\"}]}",
          "not JSON: " + key + " of Nenita"
        })
      for (int status : new int[] {401, 500, 200}) {
        payMongo.reset();
        payMongo.answers(status, body);
        var failure =
            assertThrows(
                ProviderFailure.class,
                () -> client.registerWebhook(new Secret(key), "https://county.example/hook"));
        assertEquals(status == 401 ? Kind.KEY_REJECTED : Kind.UNAVAILABLE, failure.kind());
        var printed = new StringWriter();
        failure.printStackTrace(new PrintWriter(printed, true));
        assertFalse(printed.toString().contains("qqqqqqqq"), "it has the key");
        assertFalse(printed.toString().contains("Nenita"), "it has PayMongo's answer");
      }
    payMongo.reset();
  }
}
