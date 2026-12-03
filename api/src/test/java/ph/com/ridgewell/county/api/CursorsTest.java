package ph.com.ridgewell.county.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Paging.ProductKey;
import ph.com.ridgewell.county.domain.Paging.ResellerKey;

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
}
