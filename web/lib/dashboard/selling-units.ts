import type { ProductView, SellingUnitEditInput, SellingUnitInput, SellingUnitView, UnitView } from "../api-types";

export type SellingUnitErrors = { unitId?: string; contains?: string; price?: string; form?: string };

export function validateContains(_text: string): string | null {
  throw new Error("not built");
}

export function sellingUnitInput(_data: FormData): { ok: true; input: SellingUnitInput } | { ok: false; errors: SellingUnitErrors } {
  throw new Error("not built");
}

export function sellingUnitEdit(_sellingUnit: Pick<SellingUnitView, "price">, _change: Partial<SellingUnitEditInput>): SellingUnitEditInput {
  throw new Error("not built");
}

export function containsText(_product: Pick<ProductView, "unit">, _sellingUnit: Pick<SellingUnitView, "unit" | "contains">): string {
  throw new Error("not built");
}

export function unitsFor(_product: Pick<ProductView, "unitId" | "sellingUnits">, _units: UnitView[]): UnitView[] {
  throw new Error("not built");
}

export function sellingUnitFailure(_error: unknown): SellingUnitErrors {
  throw new Error("not built");
}
