import type { ProductInput, ProductView } from "../api-types";

export type ProductErrors = { name?: string; price?: string; form?: string };

export function sortProducts(products: ProductView[]): ProductView[] {
  return [...products];
}

export function validateProductName(value: string): string | null {
  void value;
  return null;
}

export function validateProductPrice(value: string): string | null {
  void value;
  return null;
}

export function readProductForm(data: FormData): { ok: true; input: ProductInput } | { ok: false; errors: ProductErrors } {
  void data;
  return { ok: false, errors: {} };
}

export function productChange(field: "name" | "price", value: string, product: Pick<ProductView, "price">): Partial<ProductInput> {
  void field;
  void value;
  void product;
  return {};
}

export function productBody(product: ProductView, change: Partial<ProductInput>): ProductInput {
  void change;
  return { name: product.name, unit: product.unit, price: product.price, active: product.active };
}

export function addProductFailure(error: unknown): ProductErrors {
  void error;
  return {};
}

export function saveProductFailure(error: unknown, change: Partial<ProductInput>): string | null {
  void error;
  void change;
  return null;
}
