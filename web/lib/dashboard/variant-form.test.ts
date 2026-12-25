import { describe, expect, it } from "vitest";
import type { ProductView, SellingUnitView, VariantView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import {
  addedNote,
  addVariant,
  readVariantForm,
  unitsOfVariant,
  unlabelled,
  validateVariantLabel,
  variantEdit,
  variantFailure,
  variantOffer,
  variantsControl,
  withVariant,
} from "./variant-form";

// Plan PI10, W5: the variants of a product on the Products screen.

const LABEL_MESSAGE = "Use 1 to 40 characters.";
const PRICE_MESSAGE = "Enter a price above ₱0.00.";
const FULL = "A product has at most 20 variants";
const TAKEN = "An active variant already has this label";
const NEEDS_LABEL = "Give the existing variant a label first";

const variant = (id: number, label: string, active = true): VariantView => ({ id, productId: 3, label, active });
const sold = (id: number, of: VariantView, more: Partial<SellingUnitView> = {}): SellingUnitView => ({
  id,
  variantId: of.id,
  variantLabel: of.label,
  unitId: 2,
  unit: "pack",
  fractional: false,
  contains: 1,
  price: 120,
  active: true,
  ...more,
});
const productOf = (...variants: VariantView[]): ProductView => ({
  id: 3,
  name: "Longganisa",
  unit: "pack",
  unitId: 2,
  price: null,
  active: true,
  minOrderQuantity: 0,
  variants,
  sellingUnits: variants.map((v) => sold(v.id * 10, v)),
});
/** What an API release before variants sends. */
const older: ProductView = { ...productOf(), variants: undefined, sellingUnits: [{ ...sold(10, variant(1, "")), variantId: undefined, variantLabel: undefined }] };
const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

describe("validateVariantLabel", () => {
  it("takes 1 to 40 characters, not counting the spaces around them", () => {
    for (const text of ["5", "500 g", ` ${"x".repeat(40)} `]) expect(validateVariantLabel(text), text).toBeNull();
    for (const text of ["", "   ", "x".repeat(41)]) expect(validateVariantLabel(text), text).toBe(LABEL_MESSAGE);
  });

  it("lets a product's one variant go without", () => {
    expect(validateVariantLabel(" ", true)).toBeNull();
    expect(validateVariantLabel("x".repeat(41), true)).toBe("Use 40 characters or fewer.");
  });
});

describe("unlabelled", () => {
  it("is the product's one variant while it has no label", () => {
    expect(unlabelled(productOf(variant(1, "")))).toEqual(variant(1, ""));
    expect(unlabelled(productOf(variant(1, "250 g")))).toBeNull();
    expect(unlabelled(productOf(variant(1, "250 g"), variant(2, "500 g")))).toBeNull();
    expect(unlabelled(older)).toBeNull();
  });
});

describe("readVariantForm", () => {
  it("reads a label and a price", () => {
    expect(readVariantForm(form({ label: " 500 g ", price: "₱1,200.50" }), false)).toEqual({
      ok: true,
      form: { first: null, variant: { label: "500 g", price: 1200.5 } },
    });
  });

  it("reads the label of the variant the product has, when it asks for one", () => {
    expect(readVariantForm(form({ first: " 250 g ", label: "500 g", price: "230" }), true)).toEqual({
      ok: true,
      form: { first: "250 g", variant: { label: "500 g", price: 230 } },
    });
  });

  it("names every field at fault", () => {
    expect(readVariantForm(form({ first: "", label: " ", price: "0" }), true)).toEqual({
      ok: false,
      errors: { first: LABEL_MESSAGE, label: LABEL_MESSAGE, price: PRICE_MESSAGE },
    });
    expect(readVariantForm(form({ label: "500 g", price: "1.234" }), false)).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
  });
});

describe("variantEdit", () => {
  it("sends the label and whether it is sold, with the change on top", () => {
    expect(variantEdit(variant(1, "250 g"), { label: "Small" })).toEqual({ label: "Small", active: true });
    expect(variantEdit(variant(1, "250 g"), { active: false })).toEqual({ label: "250 g", active: false });
  });
});

describe("addVariant", () => {
  const typed = { first: null, variant: { label: "500 g", price: 230 } };

  /** An API that answers each request in turn, with a refusal when the answer is an error. */
  function answering(...answers: unknown[]) {
    const sent: [string, string, unknown][] = [];
    const next = async <T>(method: string, path: string, body: unknown): Promise<T> => {
      sent.push([method, path, body]);
      const answer = answers.shift();
      if (answer instanceof Error) throw answer;
      return answer as T;
    };
    const api: Pick<Verbs, "put" | "post"> = { put: (path, body) => next("PUT", path, body), post: (path, body) => next("POST", path, body) };
    return { api, sent };
  }

  it("is one request when the product's variant has a label", async () => {
    const { api, sent } = answering(variant(2, "500 g"));
    const labelled: VariantView[] = [];

    expect(await addVariant(api, productOf(variant(1, "250 g")), typed, (saved) => labelled.push(saved))).toBeNull();
    expect(sent).toEqual([["POST", "/products/3/variants", { label: "500 g", price: 230 }]]);
    expect(labelled).toEqual([]);
  });

  it("labels the one variant the product has, then adds the second", async () => {
    const { api, sent } = answering(variant(1, "250 g"), variant(2, "500 g"));
    const labelled: VariantView[] = [];

    expect(await addVariant(api, productOf(variant(1, "")), { ...typed, first: "250 g" }, (saved) => labelled.push(saved))).toBeNull();
    expect(sent).toEqual([
      ["PUT", "/products/3/variants/1", { label: "250 g", active: true }],
      ["POST", "/products/3/variants", { label: "500 g", price: 230 }],
    ]);
    expect(labelled).toEqual([variant(1, "250 g")]);
  });

  it("keeps the first label when the second request is refused, and a retry sends only that one", async () => {
    let product = productOf(variant(1, ""));
    const { api, sent } = answering(variant(1, "250 g"), refused(409, { detail: TAKEN }), variant(2, "500 g"));
    const onLabelled = (saved: VariantView) => {
      product = withVariant(product, saved);
    };

    expect(await addVariant(api, product, { ...typed, first: "250 g" }, onLabelled)).toEqual({ form: TAKEN });
    expect(product.variants).toEqual([variant(1, "250 g")]);
    // The form asks for no first label any more.
    expect(unlabelled(product)).toBeNull();
    expect(await addVariant(api, product, typed, onLabelled)).toBeNull();
    expect(sent.map(([method]) => method)).toEqual(["PUT", "POST", "POST"]);
  });

  it("keeps the first label when the answer to the second request is lost", async () => {
    const { api } = answering(variant(1, "250 g"), new TypeError("Failed to fetch"));
    const labelled: VariantView[] = [];

    expect(await addVariant(api, productOf(variant(1, "")), { ...typed, first: "250 g" }, (saved) => labelled.push(saved))).toEqual({
      form: "Could not save, try again",
    });
    expect(labelled).toHaveLength(1);
  });

  it("adds nothing when the first label is refused, and says so on that label", async () => {
    const { api, sent } = answering(refused(422, { errors: { label: "size must be between 0 and 40" } }));

    expect(await addVariant(api, productOf(variant(1, "")), { ...typed, first: "250 g" }, () => {})).toEqual({ first: "size must be between 0 and 40" });
    expect(sent).toHaveLength(1);
  });

  it("puts a refused label or price of the new variant on its field", async () => {
    const { api } = answering(refused(422, { errors: { label: "must not be blank", price: "must be greater than 0" } }));

    expect(await addVariant(api, productOf(variant(1, "250 g")), typed, () => {})).toEqual({ label: "must not be blank", price: "must be greater than 0" });
  });
});

describe("withVariant", () => {
  const product = productOf(variant(1, "250 g"), variant(2, "500 g"));

  it("shows a saved variant in its place, and its label on what it is sold by", () => {
    const saved = withVariant(product, variant(2, "Half kilo", false));

    expect(saved.variants).toEqual([variant(1, "250 g"), variant(2, "Half kilo", false)]);
    expect(saved.sellingUnits?.map((s) => s.variantLabel)).toEqual(["250 g", "Half kilo"]);
  });

  it("leaves the product it was given as it was", () => {
    withVariant(product, variant(2, "Half kilo"));
    expect(product.variants?.[1].label).toBe("500 g");
  });
});

describe("variantFailure", () => {
  it.each([FULL, TAKEN, NEEDS_LABEL])("says the API's own sentence: %s", (detail) => {
    expect(variantFailure(refused(409, { detail }))).toEqual({ form: detail });
  });

  it("says try again for a conflict without one", () => {
    expect(variantFailure(refused(409))).toEqual({ form: "Could not save, try again" });
  });

  it("gives the first message of a field the form does not have to the form", () => {
    expect(variantFailure(refused(422, { errors: { active: "must not be null", body: "Send a variant" } }))).toEqual({ form: "must not be null" });
  });

  it("says when the product or the variant is gone, who may on a 403, and nothing on a 401", () => {
    expect(variantFailure(refused(404))).toEqual({ form: "This product or variant no longer exists." });
    expect(variantFailure(refused(403))).toEqual({ form: "Only the owner can do this" });
    expect(variantFailure(refused(401))).toEqual({});
    expect(variantFailure(new TypeError("Failed to fetch"))).toEqual({ form: "Could not save, try again" });
  });
});

describe("addedNote", () => {
  it("says who pays the new variant's price until it has tier prices", () => {
    expect(addedNote({ name: "Longganisa", active: true }, { label: "500 g", price: 230 })).toBe(
      "500 g is on sale at ₱230.00. Resellers on a price tier pay this price until you set a tier price.",
    );
  });

  it("does not call a variant of a product that is switched off on sale", () => {
    expect(addedNote({ name: "Longganisa", active: false }, { label: "1 kg", price: 400 })).toBe(
      "1 kg goes on sale at ₱400.00 when you make Longganisa active. Resellers on a price tier pay this price until you set a tier price.",
    );
  });
});

describe("variantsControl", () => {
  it("counts the variants of a product with several, retired ones too, for owner and staff", () => {
    const product = productOf(variant(1, "250 g"), variant(2, "500 g", false));
    expect(variantsControl(product, true)).toBe("2 variants");
    expect(variantsControl(product, false)).toBe("2 variants");
  });

  it("is there for the owner of a product with one, and for staff when it has a label to read", () => {
    expect(variantsControl(productOf(variant(1, "")), true)).toBe("Variants");
    expect(variantsControl(productOf(variant(1, "")), false)).toBeNull();
    expect(variantsControl(productOf(variant(1, "250 g")), false)).toBe("Variants");
  });

  it("opens a sole variant without a label for staff once it is retired, or nothing says why it is not sold", () => {
    expect(variantsControl(productOf(variant(1, "", false)), false)).toBe("Variants");
    expect(variantsControl(productOf(variant(1, "", false)), true)).toBe("Variants");
  });

  it("is not there for a product from an API before variants", () => {
    expect(variantsControl(older, true)).toBeNull();
  });
});

describe("what a variant is sold by", () => {
  const small = variant(1, "250 g");
  const large = variant(2, "500 g");
  const product: ProductView = {
    ...productOf(small, large),
    sellingUnits: [
      sold(10, small, { price: 120 }),
      sold(11, small, { unit: "Case", contains: 24, price: 2700 }),
      sold(12, small, { unit: "Box", contains: 6, active: false }),
      sold(20, large, { price: 230, active: false }),
    ],
  };

  it("is its own selling units, and all of them from an API before variants", () => {
    expect(unitsOfVariant(product, 1).map((s) => s.id)).toEqual([10, 11, 12]);
    expect(unitsOfVariant(product, 2).map((s) => s.id)).toEqual([20]);
    expect(unitsOfVariant(older, undefined).map((s) => s.id)).toEqual([10]);
    expect(unitsOfVariant({}, 1)).toEqual([]);
  });

  it("reads as each unit with its price, without the retired ones", () => {
    expect(variantOffer(product, 1)).toBe("pack ₱120.00, Case of 24 pack ₱2,700.00");
    expect(variantOffer(product, 2)).toBe("Not sold by any unit");
  });
});
