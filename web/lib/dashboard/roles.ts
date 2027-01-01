import type { MeView } from "../api-types";

export type Role = "owner" | "staff";

export interface NavItem {
  href: string;
  label: string;
  /** Only the owner may open this page: the API answers staff 403. */
  ownerOnly?: boolean;
  /** Shown only when the API itself said owner: an older API sends no role and has no staff. */
  roleNamed?: boolean;
}

const NAV: NavItem[] = [
  { href: "/orders", label: "Orders" },
  { href: "/quotes", label: "Quotes" },
  { href: "/discrepancies", label: "Delivery reports" },
  { href: "/production-run", label: "Production run" },
  { href: "/resellers", label: "Resellers" },
  { href: "/products", label: "Products" },
  { href: "/stock", label: "Stock" },
  { href: "/settings", label: "Settings", ownerOnly: true },
  { href: "/staff", label: "Staff", ownerOnly: true, roleNamed: true },
  { href: "/audit-log", label: "Audit log", ownerOnly: true, roleNamed: true },
  { href: "/reports", label: "Reports", ownerOnly: true, roleNamed: true },
];

/**
 * What the caller is in their business, or null when they have none. An API that has no staff
 * sends a business with no role, and every member of that business is its owner.
 */
export function roleOf(me: Pick<MeView, "tenant" | "role">): Role | null {
  if (!me.tenant) return null;
  return me.role ?? "owner";
}

/** Whether the caller may do what only the owner may. Not for a caller with no business. */
export function isOwner(role: Role | null): boolean {
  return role === "owner";
}

/** The dashboard's navigation for this caller: without what the API refuses to anyone but the owner. */
export function navFor(me: Pick<MeView, "tenant" | "role">): NavItem[] {
  const owner = isOwner(roleOf(me));
  return NAV.filter((item) => (owner || !item.ownerOnly) && (!item.roleNamed || me.role === "owner"));
}

/** The same links as the bar shows them: the day's work, then what runs the business. */
export function navGroups(me: Pick<MeView, "tenant" | "role">): NavItem[][] {
  void me;
  return [];
}
