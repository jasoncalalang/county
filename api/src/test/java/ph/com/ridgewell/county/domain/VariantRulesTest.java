package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What a variant of a product may be called (plan PI10, D1). */
class VariantRulesTest {
  @Test
  void aLabelIsStoredTrimmed() {
    assertEquals("500 g", VariantRules.label("  500 g \n"));
    assertEquals("", VariantRules.label("   "));
  }

  @Test
  void aLabelWithNothingToSeeInItIsNone() {
    assertEquals("", VariantRules.label("\u00a0"), "a no-break space");
    assertEquals("", VariantRules.label(" \u200b\ufeff"), "zero-width spaces");
    assertEquals("", VariantRules.label("\u3000\u2060"), "an ideographic space, a word joiner");
    assertEquals("500\u00a0g", VariantRules.label("500\u00a0g"), "a space inside a label stays");
  }

  @Test
  void onlyAProductsSoleVariantHasNoLabel() {
    assertTrue(VariantRules.allows("", 1), "none on the only variant");
    assertFalse(VariantRules.allows("", 2), "none beside another variant");
    assertTrue(VariantRules.allows("500 g", 1), "a label on the only variant");
    assertTrue(VariantRules.allows("500 g", 20), "a label on one of twenty");
  }

  @Test
  void aVariantIsNamedByItsProductAndItsLabelIfItHasOne() {
    assertEquals("Longganisa 500 g", VariantRules.named("Longganisa", "500 g"));
    assertEquals("Longganisa", VariantRules.named("Longganisa", ""));
  }
}
