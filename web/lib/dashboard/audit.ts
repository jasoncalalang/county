import type { AuditArea, AuditEntryView } from "../api-types";

/** One chip of the audit log: the area it sends, null for every area. */
export interface AuditAreaChip {
  area: AuditArea | null;
  label: string;
}

export const AUDIT_AREAS: AuditAreaChip[] = [];

/** The area the address asks for; anything the page does not list is every area. */
export function auditArea(wanted: string | null): AuditArea | null {
  void wanted;
  throw new Error("not built");
}

/** What the entry did, in one sentence with the names it refers to. */
export function auditSentence(entry: AuditEntryView): string {
  void entry;
  throw new Error("not built");
}

/** One line for each field the entry changed. */
export function auditChangeLines(entry: Pick<AuditEntryView, "changes">): string[] {
  void entry;
  throw new Error("not built");
}

/** Who made the change: their name, else what they are in the business. */
export function auditActor(entry: Pick<AuditEntryView, "actorName" | "actorRole">): string {
  void entry;
  throw new Error("not built");
}
