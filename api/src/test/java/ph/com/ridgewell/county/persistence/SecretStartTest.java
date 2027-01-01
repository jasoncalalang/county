package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A start with a sealing key that is none (plan PI17, A-U2, T12). */
class SecretStartTest {
  private static final String SHORT = Base64.getEncoder().encodeToString(new byte[31]);

  private static IllegalStateException start(String current, String previous) {
    var rotation = new SecretRotation();
    rotation.box = () -> new SecretBox(Optional.of(current), Optional.ofNullable(previous));
    return assertThrows(IllegalStateException.class, () -> rotation.atStart(null));
  }

  /** The whole message: it has the variable and nothing of the value. */
  private static void says(String message, IllegalStateException failure) {
    assertEquals(message, failure.getMessage());
    assertNull(failure.getCause());
  }

  @Test
  void aKeyThatIsNot32BytesFailsTheStartByTheNameOfItsVariable() {
    says("COUNTY_SECRETS_KEY is not 32 bytes in base64", start(SHORT, null));
    says("COUNTY_SECRETS_KEY_PREVIOUS is not 32 bytes in base64", start(Boxes.key(), SHORT));
  }
}
