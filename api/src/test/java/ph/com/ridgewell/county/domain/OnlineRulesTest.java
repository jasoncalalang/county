package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Plan PI17, A-R1. No key here is written out: each is built, so that none looks like a real one. */
class OnlineRulesTest {
  private static final String BODY = "a1B2".repeat(6);

  private static Secret key(String prefix, String body) {
    return new Secret(prefix + body);
  }

  @Test
  void aSecretKeyIsOfTheModeItsPrefixNames() {
    assertEquals(OnlineRules.Mode.TEST, OnlineRules.mode(key("sk_test_", BODY)));
    assertEquals(OnlineRules.Mode.LIVE, OnlineRules.mode(key("sk_live_", BODY)));
    assertEquals(OnlineRules.Mode.TEST, OnlineRules.mode(key("sk_test_", "a".repeat(8))));
    assertEquals(OnlineRules.Mode.LIVE, OnlineRules.mode(key("sk_live_", "a".repeat(192))));
  }

  // T11
  @Test
  void whatIsNoSecretKeyIsRefusedAndTheRefusalDoesNotRepeatIt() {
    for (Secret bad :
        List.of(
            new Secret(""),
            new Secret("   "),
            key("sk_live_", "a".repeat(193)),
            key("pk_test_", BODY),
            key("pk_live_", BODY),
            key("sk_other_", BODY),
            key("SK_TEST_", BODY),
            key("sk_test_", BODY + " " + BODY),
            key(" sk_test_", BODY),
            key("sk_test_", BODY + "\n"),
            key("sk_test_", BODY + "\0"),
            key("sk_test_", BODY + "-"),
            key("sk_test_", "a".repeat(7)))) {
      var refusal = assertThrows(IllegalArgumentException.class, () -> OnlineRules.mode(bad));
      assertFalse(refusal.getMessage().contains(BODY), refusal.getMessage());
      assertFalse(refusal.getMessage().contains("aaaaaaa"), refusal.getMessage());
    }
  }

  @Test
  void aPublicKeyIsToldApartFromWhatIsNoKey() {
    var ofPublic =
        assertThrows(
            IllegalArgumentException.class, () -> OnlineRules.mode(key("pk_test_", BODY)));
    var ofNothing =
        assertThrows(IllegalArgumentException.class, () -> OnlineRules.mode(new Secret("hello")));
    assertTrue(ofPublic.getMessage().contains("public key"), ofPublic.getMessage());
    assertFalse(ofNothing.getMessage().contains("public key"), ofNothing.getMessage());
  }

  // T9
  @Test
  void aSecretPrintsAsNothingButThatItIsOne() {
    Secret secret = key("sk_test_", BODY);
    assertEquals("[secret]", secret.toString());
    assertEquals("key: [secret]", "key: " + secret);
    assertEquals("[secret]", String.format("%s", secret));
  }

  @Test
  void aSecretIsJudgedByItsLengthAndFormAndReadOnlyByItsReveal() {
    Secret secret = key("sk_test_", BODY);
    assertEquals(32, secret.length());
    assertTrue(secret.matches(Pattern.compile("sk_test_[A-Za-z0-9]+")));
    assertFalse(secret.matches(Pattern.compile("sk_test_")), "the whole text, not a part");
    assertEquals("sk_test_" + BODY, secret.reveal());
  }

  @Test
  void twoSecretsOfOneTextAreEqualAndTheirHashSaysNothing() {
    assertEquals(key("sk_test_", BODY), key("sk_test_", BODY));
    assertNotEquals(key("sk_test_", BODY), key("sk_live_", BODY));
    assertEquals(key("sk_test_", BODY).hashCode(), key("sk_live_", BODY).hashCode());
  }
}
