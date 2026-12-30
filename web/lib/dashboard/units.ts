import type { UnitEditInput, UnitInput, UnitView } from "../api-types";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";

export type UnitErrors = { name?: string; form?: string };

/** One choice of a select of units, or of anything else that is retired. */
export interface UnitChoice {
  id: number;
  label: string;
}

const NAME_MESSAGE = "Use 1 to 20 characters.";
/** The API's refusal of a unit past the most a business has; its other conflict is the name. */
const FULL = "A business has at most 50 units";

export function validateUnitName(text: string): string | null {
  const name = text.trim();
  return name && name.length <= 20 ? null : NAME_MESSAGE;
}

/** Reads the add-unit form into a request, or the message under its name. */
export function unitInput(data: FormData): { ok: true; input: UnitInput } | { ok: false; errors: UnitErrors } {
  const name = String(data.get("name") ?? "").trim();
  const nameError = validateUnitName(name);
  return nameError ? { ok: false, errors: { name: nameError } } : { ok: true, input: { name, fractional: data.has("fractional") } };
}

/** The body of a rename, a retire or a restore; a rename leaves `active` to what is stored. */
export function unitEdit(unit: Pick<UnitView, "name">, change: Partial<UnitEditInput>): UnitEditInput {
  return { ...change, name: (change.name ?? unit.name).trim() };
}

/** Active units first, each group by name, as the API lists them. */
export function sortUnits(units: UnitView[]): UnitView[] {
  return [...units].sort((a, b) => Number(b.active) - Number(a.active) || a.name.localeCompare(b.name, "en", { sensitivity: "base" }) || a.id - b.id);
}

/** The active units, and a product's own when it is retired: it may stay on it. */
export function unitChoices(units: Pick<UnitView, "id" | "name" | "active">[], currentId?: number): UnitChoice[] {
  const retired = units.filter((unit) => !unit.active && unit.id === currentId);
  return [
    ...units.filter((unit) => unit.active).map(({ id, name }) => ({ id, label: name })),
    ...retired.map(({ id, name }) => ({ id, label: `${name} (retired)` })),
  ];
}

/** What to say about a refused add or save, or null when already on the way to sign-in. */
export function unitFailure(error: unknown): string | null {
  if (hasStatus(error, 409)) {
    return error.message === FULL ? `${FULL}, retired ones included. Rename or restore one you have.` : "Another active unit has that name.";
  }
  if (hasStatus(error, 404)) return "This unit no longer exists.";
  const fields = fieldErrors(error);
  return fields ? Object.values(fields)[0] : unexpectedFailure(error);
}
