// The lines of a form that has more or fewer of them: a recipe, a purchase order, a transfer. The key
// of a line stays its own while others come and go.

interface Row {
  key: number;
}

/** The form with one more line, after the others; the same when it has as many as one may. */
export function addRow<R extends Row, D extends { rows: R[] }>(draft: D, blank: Omit<R, "key">, most: number): D {
  if (draft.rows.length >= most) return draft;
  const key = Math.max(-1, ...draft.rows.map((row) => row.key)) + 1;
  return { ...draft, rows: [...draft.rows, { ...blank, key }] };
}

export function dropRow<D extends { rows: Row[] }>(draft: D, key: number): D {
  return { ...draft, rows: draft.rows.filter((row) => row.key !== key) };
}

export function changeRow<R extends Row, D extends { rows: R[] }>(draft: D, key: number, change: (row: R) => Partial<Omit<R, "key">>): D {
  return { ...draft, rows: draft.rows.map((row) => (row.key === key ? { ...row, ...change(row) } : row)) };
}

/** The messages of the lines with one more, under a field of one of them. */
export function underRow<E extends object>(rows: Record<number, E> | undefined, key: number, field: keyof E, message: string): Record<number, E> {
  return { ...rows, [key]: { ...rows?.[key], [field]: message } as E };
}
