import type { MeView } from "../api-types";

export type Role = "owner" | "staff";

const GROUPS = ["work", "business"] as const;

export interface NavItem {
  href: string;
  label: string;
  /** The day's work, or what runs the business: the bar shows the two apart. */
  group: (typeof GROUPS)[number];
  /** Only the owner may open this page: the API answers staff 403. */
  ownerOnly?: boolean;
  /** Shown only when the API itself said owner: an older API sends no role and has no staff. */
  roleNamed?: boolean;
}

const NAV: NavItem[] = [
  { href: "/orders", label: "Orders", group: "work" },
  { href: "/notifications", label: "Notifications", group: "work" },
  { href: "/quotes", label: "Quotes", group: "work" },
  { href: "/discrepancies", label: "Delivery reports", group: "work" },
  { href: "/production-run", label: "Production run", group: "work" },
  { href: "/resellers", label: "Resellers", group: "work" },
  { href: "/products", label: "Products", group: "work" },
  { href: "/stock", label: "Stock", group: "work" },
  { href: "/settings", label: "Settings", group: "business", ownerOnly: true },
  { href: "/staff", label: "Staff", group: "business", ownerOnly: true, roleNamed: true },
  { href: "/audit-log", label: "Audit log", group: "business", ownerOnly: true, roleNamed: true },
  { href: "/reports", label: "Reports", group: "business", ownerOnly: true, roleNamed: true },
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

/** The same links by group, without a group that has none. */
export function navGroups(me: Pick<MeView, "tenant" | "role">): NavItem[][] {
  const items = navFor(me);
  return GROUPS.map((name) => items.filter((item) => item.group === name)).filter((group) => group.length > 0);
}
