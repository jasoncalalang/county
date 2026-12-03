import type { QueryValue, Rows } from "./paging";

// The rows a paged screen holds, and the query they were read under.

export interface Held<T> extends Rows<T> {
  key: string;
  searching: boolean;
}

export function hold<T>(rows: Rows<T>, query: Record<string, QueryValue>): Held<T> {
  throw new Error("not implemented");
}

export function rowsUnder<T>(held: Held<T> | null, key: string): Held<T> | null {
  throw new Error("not implemented");
}

export function searchable<T>(held: Held<T> | null): boolean {
  throw new Error("not implemented");
}
