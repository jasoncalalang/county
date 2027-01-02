package ph.com.ridgewell.county.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OrderRules.Status;
import ph.com.ridgewell.county.domain.Paging.AuditKey;
import ph.com.ridgewell.county.domain.Paging.NotificationKey;
import ph.com.ridgewell.county.domain.Paging.OrderKey;
import ph.com.ridgewell.county.domain.Paging.PaymentKey;
import ph.com.ridgewell.county.domain.Paging.ProductKey;
import ph.com.ridgewell.county.domain.Paging.PurchaseKey;
import ph.com.ridgewell.county.domain.Paging.QuoteKey;
import ph.com.ridgewell.county.domain.Paging.ReceivingKey;
import ph.com.ridgewell.county.domain.Paging.ResellerKey;
import ph.com.ridgewell.county.domain.Paging.RunKey;
import ph.com.ridgewell.county.domain.Paging.SmsKey;

/**
 * A cursor is a position in one list's order and nothing else (plan PI4, threat A1 and A3). The
 * codecs are plain code, so these tests need no server.
 */
class CursorsTest {
  private static String b64(String text) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
  }

  private static String unb64(String cursor) {
    return new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
  }

  private static String name(int length) {
    return "a".repeat(length);
  }

  @Test
  void theProductAndResellerCodecsGiveBackTheKeyTheyEncoded() {
    for (ProductKey key :
        List.of(
            new ProductKey(true, 1),
            new ProductKey(false, 12),
            new ProductKey(true, Long.MAX_VALUE))) {
      assertEquals(Optional.of(key), Cursors.PRODUCTS.decode(Cursors.PRODUCTS.encode(key)));
    }
    for (ResellerKey key :
        List.of(
            new ResellerKey("aling rosa", 5),
            new ResellerKey("", 1),
            new ResellerKey("ñandu \"the\" \\ boss 🙂", Long.MAX_VALUE),
            new ResellerKey("tab\tand\nnewline", 7))) {
      assertEquals(Optional.of(key), Cursors.RESELLERS.decode(Cursors.RESELLERS.encode(key)));
    }
  }

  @Test
  void aCursorIsUnpaddedBase64urlOfTheListTagAndTheKeyOnly() {
    String product = Cursors.PRODUCTS.encode(new ProductKey(true, 12));
    String reseller = Cursors.RESELLERS.encode(new ResellerKey("aling rosa", 5));
    for (String cursor : List.of(product, reseller))
      assertTrue(Pattern.matches("[A-Za-z0-9_-]+", cursor), cursor);
    assertEquals("[\"p\",true,12]", unb64(product));
    assertEquals("[\"r\",\"aling rosa\",5]", unb64(reseller));
  }

  /** Text a product cursor must refuse, each as the text of a cursor. */
  private static List<String> notAProductCursor() {
    return List.of(
        "",
        " ",
        "!!!",
        "ab+/",
        "ab==",
        b64("[\"p\",true,12]") + "=",
        b64("hello"),
        b64("[\"p\",true,"),
        b64("{\"p\":true}"),
        b64("\"p\""),
        b64("12"),
        b64("null"),
        b64("[\"p\",true,12] x"),
        b64("[\"p\",true,12][\"p\",true,13]"),
        // another list's cursor, and a tag that is no list's
        b64("[\"r\",\"aling rosa\",5]"),
        b64("[\"o\",\"placed\",5]"),
        b64("[\"x\",true,12]"),
        b64("[true,true,12]"),
        // the wrong length
        b64("[]"),
        b64("[\"p\"]"),
        b64("[\"p\",true]"),
        b64("[\"p\",true,12,13]"),
        // the wrong types
        b64("[\"p\",\"true\",12]"),
        b64("[\"p\",1,12]"),
        b64("[\"p\",null,12]"),
        b64("[\"p\",true,\"12\"]"),
        b64("[\"p\",true,1.5]"),
        b64("[\"p\",true,1e2]"),
        b64("[\"p\",true,null]"),
        b64("[\"p\",true,[12]]"),
        b64("[\"p\",true,true]"),
        // an id under 1, and one that is no long
        b64("[\"p\",true,0]"),
        b64("[\"p\",true,-1]"),
        b64("[\"p\",true,99999999999999999999]"),
        // bytes that are not UTF-8
        Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[] {(byte) 0xff, (byte) 0xfe}));
  }

  private static List<String> notAResellerCursor() {
    return List.of(
        "",
        "!!!",
        b64("hello"),
        b64("[\"r\",\"rosa\",5] x"),
        b64("[\"p\",true,12]"),
        b64("[\"q\",5]"),
        b64("[\"r\",\"rosa\"]"),
        b64("[\"r\",\"rosa\",5,6]"),
        b64("[\"r\",5,5]"),
        b64("[\"r\",null,5]"),
        b64("[\"r\",[\"rosa\"],5]"),
        b64("[\"r\",\"rosa\",\"5\"]"),
        b64("[\"r\",\"rosa\",5.5]"),
        b64("[\"r\",\"rosa\",0]"),
        b64("[\"r\",\"rosa\",-3]"),
        b64("[\"r\",\"rosa\",99999999999999999999]"),
        // a NUL in the name, which PostgreSQL refuses
        b64("[\"r\",\"ro\\u0000sa\",5]"),
        b64("[\"r\",\"\\u0000\",5]"));
  }

  @Test
  void decodingRefusesWhatIsNotAProductCursor() {
    for (String text : notAProductCursor())
      assertEquals(Optional.empty(), Cursors.PRODUCTS.decode(text), text);
  }

  @Test
  void decodingRefusesWhatIsNotAResellerCursor() {
    for (String text : notAResellerCursor())
      assertEquals(Optional.empty(), Cursors.RESELLERS.decode(text), text);
    // The product cursor of the other test is refused here too.
    assertEquals(Optional.empty(), Cursors.RESELLERS.decode(b64("[\"p\",true,12]")));
  }

  @Test
  void decodingRefusesMoreThan1024CharactersAndTakesExactly1024() {
    // 768 bytes of JSON encode to exactly 1 024 characters; the JSON around the name is 10 bytes.
    String fits = b64("[\"r\",\"" + name(758) + "\",1]");
    String over = b64("[\"r\",\"" + name(759) + "\",1]");
    assertEquals(1024, fits.length());
    assertTrue(over.length() > 1024);
    assertEquals(Optional.of(new ResellerKey(name(758), 1)), Cursors.RESELLERS.decode(fits));
    assertEquals(Optional.empty(), Cursors.RESELLERS.decode(over));
    assertEquals(Optional.empty(), Cursors.RESELLERS.decode("A".repeat(2000)));
    assertEquals(Optional.empty(), Cursors.PRODUCTS.decode("A".repeat(1025)));
  }

  @Test
  void aNestedCursorWithinTheLimitIsRefusedNotACrash() {
    assertEquals(Optional.empty(), Cursors.PRODUCTS.decode(b64("[".repeat(300) + "]".repeat(300))));
    assertEquals(Optional.empty(), Cursors.RESELLERS.decode(b64("[\"r\"," + "[".repeat(300))));
  }

  @Test
  void theOrderAndQuoteCodecsGiveBackTheKeyTheyEncoded() {
    for (Status status : Status.values())
      for (long number : List.of(1L, 12L, Long.MAX_VALUE)) {
        var key = new OrderKey(status, number);
        assertEquals(Optional.of(key), Cursors.ORDERS.decode(Cursors.ORDERS.encode(key)));
      }
    for (long number : List.of(1L, 7L, Long.MAX_VALUE)) {
      var key = new QuoteKey(number);
      assertEquals(Optional.of(key), Cursors.QUOTES.decode(Cursors.QUOTES.encode(key)));
    }
  }

  @Test
  void anOrderOrQuoteCursorIsTheListTagAndTheKeyOnly() {
    String order = Cursors.ORDERS.encode(new OrderKey(Status.CONFIRMED, 12));
    String quote = Cursors.QUOTES.encode(new QuoteKey(7));
    for (String cursor : List.of(order, quote))
      assertTrue(Pattern.matches("[A-Za-z0-9_-]+", cursor), cursor);
    assertEquals("[\"o\",\"confirmed\",12]", unb64(order));
    assertEquals("[\"q\",7]", unb64(quote));
  }

  private static List<String> notAnOrderCursor() {
    return List.of(
        "",
        "!!!",
        b64("hello"),
        b64("[\"o\",\"placed\",12] x"),
        // another list's cursor
        b64("[\"q\",12]"),
        b64("[\"p\",true,12]"),
        b64("[\"r\",\"rosa\",12]"),
        // the wrong length
        b64("[\"o\"]"),
        b64("[\"o\",\"placed\"]"),
        b64("[\"o\",\"placed\",12,13]"),
        // a status that is not the exact text of one
        b64("[\"o\",\"Placed\",12]"),
        b64("[\"o\",\"PLACED\",12]"),
        b64("[\"o\",\" placed\",12]"),
        b64("[\"o\",\"placed \",12]"),
        b64("[\"o\",\"shipped\",12]"),
        b64("[\"o\",\"sent\",12]"),
        b64("[\"o\",\"\",12]"),
        b64("[\"o\",\"plac\\u0000ed\",12]"),
        b64("[\"o\",0,12]"),
        b64("[\"o\",null,12]"),
        b64("[\"o\",true,12]"),
        // a number under 1, and the wrong types
        b64("[\"o\",\"placed\",0]"),
        b64("[\"o\",\"placed\",-1]"),
        b64("[\"o\",\"placed\",99999999999999999999]"),
        b64("[\"o\",\"placed\",\"12\"]"),
        b64("[\"o\",\"placed\",1.5]"),
        b64("[\"o\",\"placed\",null]"),
        b64("[\"o\",\"placed\",[12]]"));
  }

  private static List<String> notAQuoteCursor() {
    return List.of(
        "",
        "!!!",
        b64("hello"),
        b64("[\"q\",7] x"),
        b64("[\"o\",\"placed\",7]"),
        b64("[\"p\",7]"),
        b64("[\"q\"]"),
        b64("[\"q\",7,8]"),
        b64("[\"q\",0]"),
        b64("[\"q\",-7]"),
        b64("[\"q\",99999999999999999999]"),
        b64("[\"q\",\"7\"]"),
        b64("[\"q\",7.5]"),
        b64("[\"q\",null]"),
        b64("[\"q\",true]"));
  }

  @Test
  void decodingRefusesWhatIsNotAnOrderCursor() {
    for (String text : notAnOrderCursor())
      assertEquals(Optional.empty(), Cursors.ORDERS.decode(text), text);
    // Another list's own cursor, made by its codec, is refused too.
    assertEquals(Optional.empty(), Cursors.ORDERS.decode(Cursors.QUOTES.encode(new QuoteKey(12))));
    assertEquals(Optional.empty(), Cursors.ORDERS.decode(Cursors.PRODUCTS.encode(new ProductKey(true, 12))));
  }

  @Test
  void decodingRefusesWhatIsNotAQuoteCursor() {
    for (String text : notAQuoteCursor())
      assertEquals(Optional.empty(), Cursors.QUOTES.decode(text), text);
    assertEquals(
        Optional.empty(), Cursors.QUOTES.decode(Cursors.ORDERS.encode(new OrderKey(Status.PLACED, 7))));
    assertEquals(Optional.empty(), Cursors.QUOTES.decode(Cursors.RESELLERS.encode(new ResellerKey("rosa", 7))));
  }

  @Test
  void theOtherListsRefuseAnOrderOrQuoteCursor() {
    String order = Cursors.ORDERS.encode(new OrderKey(Status.PLACED, 7));
    String quote = Cursors.QUOTES.encode(new QuoteKey(7));
    for (String cursor : List.of(order, quote)) {
      assertEquals(Optional.empty(), Cursors.PRODUCTS.decode(cursor));
      assertEquals(Optional.empty(), Cursors.RESELLERS.decode(cursor));
    }
  }

  @Test
  void theAuditCodecGivesBackTheKeyItEncodedAndHoldsTheTagAndTheIdOnly() {
    for (long id : List.of(1L, 51L, Long.MAX_VALUE)) {
      var key = new AuditKey(id);
      assertEquals(Optional.of(key), Cursors.AUDIT.decode(Cursors.AUDIT.encode(key)));
    }
    assertEquals("[\"a\",51]", unb64(Cursors.AUDIT.encode(new AuditKey(51))));
  }

  // Plan PI13, B15
  @Test
  void theCursorOfARunIsOfNoResellerAndTheirsOfNoRun() {
    var key = new RunKey(51);
    assertEquals("[\"r\",51]", unb64(Cursors.RUNS.encode(key)));
    assertEquals(Optional.of(key), Cursors.RUNS.decode(Cursors.RUNS.encode(key)));
    assertEquals(Optional.empty(), Cursors.RESELLERS.decode(Cursors.RUNS.encode(key)));
    assertEquals(
        Optional.empty(),
        Cursors.RUNS.decode(Cursors.RESELLERS.encode(new ResellerKey("rosa", 51))));
    for (String text :
        List.of(b64("[\"r\",0]"), b64("[\"r\",\"51\"]"), b64("[\"r\"]"), b64("[\"R\",51]")))
      assertEquals(Optional.empty(), Cursors.RUNS.decode(text), text);
  }

  @Test
  void decodingRefusesWhatIsNotAnAuditCursor() {
    for (String text :
        List.of(
            b64("[\"a\",0]"),
            b64("[\"a\",-1]"),
            b64("[\"a\",\"51\"]"),
            b64("[\"a\",1.5]"),
            b64("[\"a\",null]"),
            b64("[\"a\"]"),
            b64("[\"a\",51,52]"),
            b64("[\"A\",51]"),
            b64("[\"a\",99999999999999999999]")))
      assertEquals(Optional.empty(), Cursors.AUDIT.decode(text), text);
    assertEquals(Optional.empty(), Cursors.AUDIT.decode(Cursors.QUOTES.encode(new QuoteKey(51))));
    assertEquals(
        Optional.empty(), Cursors.AUDIT.decode(Cursors.PRODUCTS.encode(new ProductKey(true, 51))));
    assertEquals(Optional.empty(), Cursors.QUOTES.decode(Cursors.AUDIT.encode(new AuditKey(51))));
  }

  // Plan PI14, P10
  @Test
  void theCursorOfAPurchaseOrderIsOfNoOtherListAndTheirsOfNoPurchaseOrder() {
    var key = new PurchaseKey(51);
    assertEquals("[\"po\",51]", unb64(Cursors.PURCHASE_ORDERS.encode(key)));
    assertEquals(
        Optional.of(key), Cursors.PURCHASE_ORDERS.decode(Cursors.PURCHASE_ORDERS.encode(key)));
    for (var other : List.of(Cursors.PRODUCTS, Cursors.RESELLERS, Cursors.RUNS, Cursors.QUOTES))
      assertEquals(Optional.empty(), other.decode(Cursors.PURCHASE_ORDERS.encode(key)));
    for (String text :
        List.of(
            Cursors.PRODUCTS.encode(new ProductKey(true, 51)),
            Cursors.RESELLERS.encode(new ResellerKey("rosa", 51)),
            Cursors.RUNS.encode(new RunKey(51)),
            Cursors.QUOTES.encode(new QuoteKey(51)),
            b64("[\"po\",0]"),
            b64("[\"po\",\"51\"]"),
            b64("[\"po\",51,52]"),
            b64("[\"po\"]")))
      assertEquals(Optional.empty(), Cursors.PURCHASE_ORDERS.decode(text), text);
  }

  // Plan PI14, V1
  @Test
  void theCursorOfWhatIsToComeHasADayOrNoneAndIsOfNoOtherList() {
    var dated = new ReceivingKey(LocalDate.of(2027, 1, 5), 12);
    var undated = new ReceivingKey(null, 12);
    assertEquals("[\"rcv\",\"2027-01-05\",12]", unb64(Cursors.RECEIVING.encode(dated)));
    assertEquals("[\"rcv\",null,12]", unb64(Cursors.RECEIVING.encode(undated)));
    for (var key : List.of(dated, undated)) {
      String text = Cursors.RECEIVING.encode(key);
      assertEquals(Optional.of(key), Cursors.RECEIVING.decode(text));
      for (var other :
          List.of(
              Cursors.PRODUCTS, Cursors.RESELLERS, Cursors.RUNS, Cursors.PURCHASE_ORDERS,
              Cursors.ORDERS))
        assertEquals(Optional.empty(), other.decode(text), text);
    }
    for (String text :
        List.of(
            Cursors.PRODUCTS.encode(new ProductKey(true, 12)),
            Cursors.RESELLERS.encode(new ResellerKey("2027-01-05", 12)),
            Cursors.RUNS.encode(new RunKey(12)),
            Cursors.PURCHASE_ORDERS.encode(new PurchaseKey(12)),
            b64("[\"rcv\",\"2027-02-30\",12]"),
            b64("[\"rcv\",\"2027-1-5\",12]"),
            b64("[\"rcv\",\"0000-01-05\",12]"),
            b64("[\"rcv\",\"+12027-01-05\",12]"),
            b64("[\"rcv\",[2027,1,5],12]"),
            b64("[\"rcv\",5,12]"),
            b64("[\"rcv\",\"\",12]"),
            b64("[\"rcv\",null,0]"),
            b64("[\"rcv\",null,\"12\"]"),
            b64("[\"rcv\",null,12,13]"),
            b64("[\"rcv\",12]")))
      assertEquals(Optional.empty(), Cursors.RECEIVING.decode(text), text);
  }

  // Plan PI16, A-L1
  @Test
  void theCursorOfAPaymentIsOfNoOtherListAndTheirsOfNoPayment() {
    var key = new PaymentKey(51);
    assertEquals("[\"pay\",51]", unb64(Cursors.PAYMENTS.encode(key)));
    assertEquals(Optional.of(key), Cursors.PAYMENTS.decode(Cursors.PAYMENTS.encode(key)));
    for (var other :
        List.of(Cursors.PRODUCTS, Cursors.RUNS, Cursors.TRANSFERS, Cursors.PURCHASE_ORDERS))
      assertEquals(Optional.empty(), other.decode(Cursors.PAYMENTS.encode(key)));
    for (String text :
        List.of(
            Cursors.RUNS.encode(new RunKey(51)),
            Cursors.PURCHASE_ORDERS.encode(new PurchaseKey(51)),
            b64("[\"pay\",0]"),
            b64("[\"pay\",\"51\"]"),
            b64("[\"pay\",51,52]"),
            b64("[\"pay\"]")))
      assertEquals(Optional.empty(), Cursors.PAYMENTS.decode(text), text);
  }

  @Test
  void theCursorOfANotificationIsOfNoOtherListAndTheirsOfNoNotification() {
    var key = new NotificationKey(51);
    assertEquals("[\"n\",51]", unb64(Cursors.NOTIFICATIONS.encode(key)));
    assertEquals(
        Optional.of(key), Cursors.NOTIFICATIONS.decode(Cursors.NOTIFICATIONS.encode(key)));
    for (var other : List.of(Cursors.PAYMENTS, Cursors.AUDIT, Cursors.MOVEMENTS))
      assertEquals(Optional.empty(), other.decode(Cursors.NOTIFICATIONS.encode(key)));
    for (String text :
        List.of(
            Cursors.PAYMENTS.encode(new PaymentKey(51)),
            b64("[\"n\",0]"),
            b64("[\"n\",-1]"),
            b64("[\"n\",\"51\"]"),
            b64("[\"n\",51,52]"),
            b64("[\"n\"]")))
      assertEquals(Optional.empty(), Cursors.NOTIFICATIONS.decode(text), text);
  }

  @Test
  void theCursorOfATextIsOfNoOtherListAndTheirsOfNoText() {
    var key = new SmsKey(51);
    assertEquals("[\"t\",51]", unb64(Cursors.SMS.encode(key)));
    assertEquals(Optional.of(key), Cursors.SMS.decode(Cursors.SMS.encode(key)));
    for (var other : List.of(Cursors.PAYMENTS, Cursors.NOTIFICATIONS, Cursors.MOVEMENTS))
      assertEquals(Optional.empty(), other.decode(Cursors.SMS.encode(key)));
    for (String text :
        List.of(
            Cursors.NOTIFICATIONS.encode(new NotificationKey(51)),
            b64("[\"t\",0]"),
            b64("[\"t\",-1]"),
            b64("[\"t\",\"51\"]"),
            b64("[\"t\",51,52]"),
            b64("[\"t\"]")))
      assertEquals(Optional.empty(), Cursors.SMS.decode(text), text);
  }
}
