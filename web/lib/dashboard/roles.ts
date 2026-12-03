import type { MeView } from "../api-types";

export type Role = "owner" | "staff";

export interface NavItem {
  href: string;
  label: string;
}

/** What the caller is in their business, or null when they have none. */
export function roleOf(me: Pick<MeView, "tenant" | "role">): Role | null {
  throw new Error(`roleOf is not written yet (${typeof me})`);
}

/** The dashboard's navigation for this caller. */
export function navFor(me: Pick<MeView, "tenant" | "role">): NavItem[] {
  throw new Error(`navFor is not written yet (${typeof me})`);
}
