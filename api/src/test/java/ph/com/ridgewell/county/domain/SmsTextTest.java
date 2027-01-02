package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a reseller is texted (plan PI19, C-D1, T7). */
class SmsTextTest {
  private static final LocalDate DELIVERY = LocalDate.parse("2027-01-05");

  private static String confirmed(String business) {
    return SmsText.confirmed(business, 12, DELIVERY, new BigDecimal("1200.00"));
  }

  @Test
  void aConfirmedOrderSaysItsNumberItsDeliveryDateAndItsTotal() {
    assertEquals(
        "Order 12 from Rosa's Bakery is confirmed for delivery on Tue, Jan 5. Total P1,200.00.",
        confirmed("Rosa's Bakery"));
    assertEquals(
        "Order 7 from Rosa's Bakery is confirmed for delivery on Wed, Sep 30. Total P0.50.",
        SmsText.confirmed(
            "Rosa's Bakery", 7, LocalDate.parse("2026-09-30"), new BigDecimal("0.50")));
  }

  @Test
  void aCancelledOrderSaysItsNumberAndWhoCancelledIt() {
    assertEquals(
        "Order 12 from Rosa's Bakery was cancelled by the supplier.",
        SmsText.cancelled("Rosa's Bakery", 12));
  }

  // The marks that a name is cut to, and what nothing in it can read as any more.
  @Test
  void aBusinessesNameIsCutToWhatCanBeNoAddress() {
    Map<String, String> names = new LinkedHashMap<>();
    names.put("rosa.ph", "rosaph");
    names.put("https://rosa.ph/a", "httpsrosapha");
    names.put("a/b", "ab");
    names.put("x@y", "xy");
    names.put("Rosa \uD83C\uDF5E Bakery", "Rosa Bakery");
    names.put("\u20B1 Store", "Store");
    names.put("Rosa\r\n\t Bakery ", "Rosa Bakery");
    names.put("Nena & Sons' Pan-de-sal 24", "Nena & Sons' Pan-de-sal 24");
    names.put("Ni\u00F1a \u00D1o\u00F1o Caf\u00E9", "Ni\u00F1a \u00D1o\u00F1o Caf\u00E9");
    names.put("\u5305\u5B50", "your supplier");
    names.put("...", "your supplier");
    names.put("", "your supplier");
    names.put("N".repeat(80), "N".repeat(30));
    names.put("N".repeat(29) + " Bakery", "N".repeat(29));
    Map<String, String> cut = new LinkedHashMap<>();
    for (String name : names.keySet())
      cut.put(
          name,
          SmsText.cancelled(name, 1)
              .replaceFirst("^Order 1 from ", "")
              .replaceFirst(" was cancelled by the supplier\\.$", ""));
    assertEquals(names, cut);
  }

  // One credit, and never the word that Semaphore drops a text for.
  @Test
  void everyTextIsOneSmsAndNoneStartsWithTest() {
    for (String name : List.of("TEST", "test kitchen", "N".repeat(80), "\u00F1".repeat(80)))
      for (String text :
          List.of(
              SmsText.confirmed(
                  name,
                  Long.MAX_VALUE,
                  LocalDate.parse("2026-09-30"),
                  new BigDecimal("9999999999.99")),
              SmsText.cancelled(name, Long.MAX_VALUE))) {
        assertTrue(text.length() <= 160, text.length() + ": " + text);
        assertTrue(text.startsWith("Order "), text);
        assertTrue(SmsText.sendable(text), text);
      }
  }

  // Its texts would be refused for ever, and nobody could say why.
  @Test
  void aBusinessCalledByItsWebAddressStillTexts() {
    Map<String, String> names = new LinkedHashMap<>();
    names.put("www.rosa.ph", "rosaph");
    names.put("W.W.W. Trading", "Trading");
    names.put("wwwWww", "your supplier");
    for (var name : names.entrySet()) {
      String text = SmsText.cancelled(name.getKey(), 1);
      assertTrue(SmsText.sendable(text), text);
      assertEquals(
          "Order 1 from " + name.getValue() + " was cancelled by the supplier.", text);
    }
  }

  @Test
  void whatIsNoPlainSmsOfOneCreditOrHasTheShapeOfAnAddressIsNotSendable() {
    String full = "a".repeat(160);
    assertTrue(SmsText.sendable(full));
    assertTrue(SmsText.sendable("Order 12. Total P1,200.00. Ni\u00F1a & Sons' tests"));
    for (String refused :
        List.of(
            full + "a",
            "",
            "rosa.ph",
            "Order 12 at Rosa.PH now",
            "see //rosa",
            "see www rosa",
            "see WWW rosa",
            "rosa@example",
            "TEST",
            "test 12",
            "Testing",
            "P1,200.00 \u20B1",
            "\u201CRosa\u201D",
            "Rosa\u2019s",
            "a [b]",
            "a\u000Cb",
            "a\nb",
            "\u5305"))
      assertFalse(SmsText.sendable(refused), refused);
  }
}
