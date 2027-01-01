package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.domain.OrderRules.Status.CANCELLED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.CONFIRMED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.DELIVERED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.PLACED;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

  // B-R1
  @Test
  void anOrderIsOfferedWhileItOwesAPesoAndIsNeitherCancelledNorMarked() {
    for (var status : List.of(PLACED, CONFIRMED, DELIVERED)) {
      assertTrue(OnlineRules.offered(owing("1000", "0", status), status, false), status.wire());
      assertTrue(OnlineRules.offered(owing("1000", "999", status), status, false), status.wire());
      assertFalse(OnlineRules.offered(owing("1000", "999.01", status), status, false), "0.99");
      assertFalse(OnlineRules.offered(owing("1000", "1000", status), status, false), "paid");
      assertFalse(OnlineRules.offered(owing("1000", "0", status), status, true), "marked");
    }
    assertFalse(OnlineRules.offered(owing("1000", "0", CANCELLED), CANCELLED, false));
  }

  private static PaymentRecords.OrderMoney owing(
      String total, String paid, OrderRules.Status status) {
    return PaymentRecords.OrderMoney.of(
        new BigDecimal(total).setScale(2), new BigDecimal(paid), status == CANCELLED);
  }

  @Test
  void pesosAndCentavosAreTheSameMoneyExactly() {
    for (var each :
        Map.of("0.01", 1L, "1.00", 100L, "1250.50", 125_050L, "9999999999.99", 999_999_999_999L)
            .entrySet()) {
      assertEquals(each.getValue(), OnlineRules.centavos(new BigDecimal(each.getKey())));
      assertEquals(new BigDecimal(each.getKey()), OnlineRules.pesos(each.getValue()));
    }
  }

  // T8
  @Test
  void noMoneyAndMoreThanAnyAmountHoldsAreRefused() {
    for (long centavos : new long[] {0, -1, 1_000_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE})
      assertThrows(
          IllegalArgumentException.class, () -> OnlineRules.pesos(centavos), "" + centavos);
    for (String amount : List.of("0", "-1", "0.001", "10000000000.00", "1e400"))
      assertThrows(
          IllegalArgumentException.class,
          () -> OnlineRules.centavos(new BigDecimal(amount)),
          amount);
  }

  // T17
  @Test
  void theOrderGetsTheSmallerOfWhatCameAndWhatItOwesAndNothingWhenItTakesNone() {
    assertEquals(money("400.00"), OnlineRules.line(amount("1000"), amount("400"), true));
    assertEquals(money("1000.00"), OnlineRules.line(amount("1000"), amount("1200"), true));
    assertEquals(money("1000.00"), OnlineRules.line(amount("1000"), amount("1000"), true));
    assertEquals(Optional.empty(), OnlineRules.line(amount("1000"), amount("0"), true));
    assertEquals(Optional.empty(), OnlineRules.line(amount("1000"), amount("1000"), false));
  }

  private static BigDecimal amount(String pesos) {
    return new BigDecimal(pesos).setScale(2);
  }

  private static Optional<BigDecimal> money(String pesos) {
    return Optional.of(new BigDecimal(pesos));
  }
}
