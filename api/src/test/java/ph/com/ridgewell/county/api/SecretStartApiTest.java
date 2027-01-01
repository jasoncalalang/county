package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.arc.Arc;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.enterprise.context.ApplicationScoped;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.SecretBox;

/**
 * An application that has just started, and was asked nothing, has judged its sealing key: a
 * malformed one cannot wait for the first owner who connects (plan PI17, A-U2, T12).
 */
@QuarkusTest
@TestProfile(SecretStartApiTest.ForThisClassAlone.class)
class SecretStartApiTest {
  public static class ForThisClassAlone implements QuarkusTestProfile {}

  @Test
  void theBoxIsMadeAtTheStartAndNotOnFirstUse() {
    var made =
        Arc.container()
            .getActiveContext(ApplicationScoped.class)
            .getState()
            .getContextualInstances()
            .keySet();
    assertTrue(
        made.stream().anyMatch(bean -> bean.getBeanClass() == SecretBox.class),
        "the box was not made");
  }
}
