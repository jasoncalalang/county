import type { UnitEditInput, UnitInput, UnitView } from "../api-types";

export type UnitErrors = { name?: string; form?: string };

/** One choice of a product's unit select. */
export interface UnitChoice {
  id: number;
  label: string;
}

export function validateUnitName(_text: string): string | null {
  throw new Error("not built");
}

export function unitInput(_data: FormData): { ok: true; input: UnitInput } | { ok: false; errors: UnitErrors } {
  throw new Error("not built");
}

export function unitEdit(_unit: Pick<UnitView, "name">, _change: Partial<UnitEditInput>): UnitEditInput {
  throw new Error("not built");
}

export function sortUnits(_units: UnitView[]): UnitView[] {
  throw new Error("not built");
}

export function unitChoices(_units: UnitView[], _currentId?: number): UnitChoice[] {
  throw new Error("not built");
}

export function unitFailure(_error: unknown): string | null {
  throw new Error("not built");
}
