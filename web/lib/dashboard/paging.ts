import type { Page } from "../api-types";

export type Get = <T>(path: string) => Promise<T>;

export type QueryValue = string | number | null | undefined;

export interface Rows<T> {
  items: T[];
  /** A page followed the last row read, so asking for more can find rows. */
  more: boolean;
  /** False when the API answered a bare array: it ignored `limit`, `after` and `q`. */
  paged: boolean;
}

export function readPage<T>(body: unknown): Page<T> & { paged: boolean } {
  throw new Error("not implemented");
}

export function listPath(path: string, query: Record<string, QueryValue>): string {
  throw new Error("not implemented");
}

export function loadRows<T>(get: Get, path: string, query: Record<string, QueryValue>, want: number): Promise<Rows<T>> {
  throw new Error("not implemented");
}

export function searchText(input: string): string | null {
  throw new Error("not implemented");
}
