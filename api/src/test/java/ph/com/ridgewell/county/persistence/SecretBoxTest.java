package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SecretBox.Place;
import ph.com.ridgewell.county.persistence.SecretBox.Purpose;

/** Plan PI17, A-S1: what is sealed under the deployment's key, and what opens it. */
class SecretBoxTest {
  private static final String HOOK = "h".repeat(22);
  private static final Place PLACE = new Place(7, HOOK, Purpose.KEY);
  private static final Secret SECRET = new Secret("sk_test_" + "a".repeat(24));

  /** A key of so many bytes of this value, as the deployment gives it. */
  private static String key(int bytes, int value) {
    byte[] key = new byte[bytes];
    Arrays.fill(key, (byte) value);
    return Base64.getEncoder().encodeToString(key);
  }

  private static SecretBox box(String current, String previous) {
    return new SecretBox(Optional.ofNullable(current), Optional.ofNullable(previous));
  }

  @Test
  void whatIsSealedOpensWhereItWasSealed() {
    var box = box(key(32, 1), null);
    assertTrue(box.available());
    String sealed = box.seal(SECRET, PLACE);
    assertEquals(Optional.of(SECRET), box.open(sealed, PLACE));
    assertTrue(sealed.matches("v1\\.[0-9a-f]{8}\\.[A-Za-z0-9+/]+=*"), sealed);
    assertFalse(sealed.contains("sk_test_"), sealed);
  }

  @Test
  void twoSealsOfOneValueDiffer() {
    var box = box(key(32, 1), null);
    assertNotEquals(box.seal(SECRET, PLACE), box.seal(SECRET, PLACE));
  }

  // T10
  @Test
  void aValueCopiedToAnotherBusinessHookOrPurposeDoesNotOpen() {
    var box = box(key(32, 1), null);
    String sealed = box.seal(SECRET, PLACE);
    for (Place other :
        List.of(
            new Place(8, HOOK, Purpose.KEY),
            new Place(7, "i".repeat(22), Purpose.KEY),
            new Place(7, HOOK, Purpose.WEBHOOK)))
      assertEquals(Optional.empty(), box.open(sealed, other), other.toString());
  }

  // T10
  @Test
  void aValueWithAnyOneCharacterChangedOrCutDoesNotOpen() {
    var box = box(key(32, 1), null);
    String sealed = box.seal(SECRET, PLACE);
    for (int i = 0; i < sealed.length(); i++)
      for (char other : "aB1=.".toCharArray()) {
        if (sealed.charAt(i) == other) continue;
        String changed = sealed.substring(0, i) + other + sealed.substring(i + 1);
        assertEquals(Optional.empty(), box.open(changed, PLACE), i + " to " + other);
      }
    for (int length = 0; length < sealed.length(); length++)
      assertEquals(Optional.empty(), box.open(sealed.substring(0, length), PLACE), "cut " + length);
  }

  /** The last character before the padding has bits that stand for nothing: they are read too. */
  @Test
  void aValueWrittenInAnotherWayDoesNotOpen() {
    var box = box(key(32, 1), null);
    // 12 bytes of nonce, 33 of text and 16 of tag are one more than threes: two characters pad it.
    String sealed = box.seal(new Secret("a".repeat(33)), PLACE);
    assertTrue(sealed.endsWith("=="), sealed);
    int last = sealed.length() - 3;
    String digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    String other =
        sealed.substring(0, last)
            + digits.charAt(digits.indexOf(sealed.charAt(last)) + 1)
            + sealed.substring(last + 1);
    assertEquals(Optional.empty(), box.open(other, PLACE));
    assertEquals(Optional.empty(), box.open(sealed.substring(0, last + 1), PLACE));
  }

  @Test
  void aValueSealedByTheKeyBeforeOpensWhileItIsGiven() {
    String sealed = box(key(32, 1), null).seal(SECRET, PLACE);
    assertEquals(Optional.of(SECRET), box(key(32, 2), key(32, 1)).open(sealed, PLACE));
    assertEquals(Optional.empty(), box(key(32, 2), null).open(sealed, PLACE));
    assertEquals(Optional.empty(), box(key(32, 2), key(32, 3)).open(sealed, PLACE));
    var both = box(key(32, 2), key(32, 1));
    assertEquals(
        Optional.of(SECRET),
        box(key(32, 2), null).open(both.seal(SECRET, PLACE), PLACE),
        "sealed under the current key");
  }

  // T12
  @Test
  void withNoKeyNothingIsSealedOrOpened() {
    String sealed = box(key(32, 1), null).seal(SECRET, PLACE);
    var box = box(null, null);
    assertFalse(box.available());
    assertEquals(Optional.empty(), box.open(sealed, PLACE));
    assertThrows(IllegalStateException.class, () -> box.seal(SECRET, PLACE));
    assertFalse(box(null, key(32, 1)).available(), "a key before is none to seal with");
  }

  // T12
  @Test
  void aKeyThatIsNot32BytesIsRefusedByTheNameOfItsVariableAndNotByItsText() {
    for (String bad :
        List.of(key(31, 77), key(33, 77), key(16, 77), "not base64!", key(32, 77) + "\n")) {
      var current = assertThrows(IllegalStateException.class, () -> box(bad, null));
      assertEquals(
          "COUNTY_SECRETS_KEY is not 32 bytes in base64", current.getMessage());
      assertEquals(null, current.getCause());
      var previous = assertThrows(IllegalStateException.class, () -> box(key(32, 1), bad));
      assertEquals(
          "COUNTY_SECRETS_KEY_PREVIOUS is not 32 bytes in base64", previous.getMessage());
      assertEquals(null, previous.getCause());
    }
  }
}
