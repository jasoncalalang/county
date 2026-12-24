package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** User input names a status only by its exact wire text. */
class WireTest {
  @Test
  void exactFindsTheConstantByItsWireText() {
    assertEquals(
        Optional.of(OrderRules.Status.PLACED), Wire.exact(OrderRules.Status.class, "placed"));
    assertEquals(
        Optional.of(OrderRules.Status.CANCELLED), Wire.exact(OrderRules.Status.class, "cancelled"));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " ", "PLACED", "Placed", "placed ", " placed", "unknown"})
  void exactFindsNothingForAnyOtherText(String text) {
    assertEquals(Optional.empty(), Wire.exact(OrderRules.Status.class, text));
  }

  @Test
  void parseStillReadsStoredTextInAnyCase() {
    assertEquals(OrderRules.Status.PLACED, Wire.parse(OrderRules.Status.class, "placed"));
    assertEquals(OrderRules.Status.PLACED, Wire.parse(OrderRules.Status.class, "PLACED"));
  }

  /** Plan PI8, D7: what an import creates, as its row and the API spell it. */
  @Test
  void anImportIsOfProductsOrOfResellers() {
    assertEquals(
        java.util.List.of("products", "resellers"),
        java.util.Arrays.stream(ImportKind.values()).map(Wire::wire).toList());
  }
}
