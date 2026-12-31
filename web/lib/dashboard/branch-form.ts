import type { BranchInput, BranchView } from "../api-types";
import type { Verbs } from "./api";
import { readBusinessForm } from "./business-form";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";

// The dialogs that add, change and close a branch (plan PI15): what each reads and sends.

/** Messages by the field they are under, and `form` for the rest. */
export type BranchErrors = Partial<Record<"name" | "cutoff" | "deliveryDays" | "form", string>>;
type Read<T> = { ok: true; input: T } | { ok: false; errors: BranchErrors };
export type NewBranch = Pick<BranchInput, "name">;

/** What a dialog does after a save: it goes, or it stays and says why. */
export type BranchSave = { ok: true; branch: BranchView } | { ok: false; errors: BranchErrors };

const MAX_NAME = 40;

function nameError(name: string): string | undefined {
  if (!name) return "Enter a name.";
  return name.length > MAX_NAME ? `Use ${MAX_NAME} characters or fewer.` : undefined;
}

/** A new branch is a name: the rest is the first branch's until it is changed. */
export function readNewBranchForm(data: FormData): Read<NewBranch> {
  const name = String(data.get("name") ?? "").trim();
  const error = nameError(name);
  return error ? { ok: false, errors: { name: error } } : { ok: true, input: { name } };
}

/** The cut-off and the days check as those of the business do. */
export function readBranchForm(data: FormData): Read<BranchInput> {
  const { input, errors: found } = readBusinessForm(data);
  const errors: BranchErrors = { ...found, name: nameError(input.name) };
  return Object.values(errors).some(Boolean) ? { ok: false, errors } : { ok: true, input };
}

export const addBranch = (api: Pick<Verbs, "post">, input: NewBranch): Promise<BranchSave> => saved(api.post<BranchView>("/branches", input));

export const changeBranch = (api: Pick<Verbs, "put">, id: number, input: BranchInput): Promise<BranchSave> => saved(api.put<BranchView>(`/branches/${id}`, input));

export const closeBranch = (api: Pick<Verbs, "post">, id: number): Promise<BranchSave> => saved(api.post<BranchView>(`/branches/${id}/close`));

async function saved(answer: Promise<BranchView>): Promise<BranchSave> {
  try {
    const branch = await answer;
    // A body that was cut off is read as {}: what it did is not known.
    return branch.id ? { ok: true, branch } : { ok: false, errors: { form: TRY_AGAIN } };
  } catch (error) {
    return { ok: false, errors: refusal(error) };
  }
}

/** A conflict is a rule, and only the API's own sentence says which. */
function refusal(error: unknown): BranchErrors {
  if (hasStatus(error, 409)) return { form: error.message };
  if (hasStatus(error, 404)) return { form: "This branch no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: BranchErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    if (name === "name" || name === "cutoff" || name === "deliveryDays") errors[name] = message;
    else errors.form ??= message;
  }
  return errors;
}
