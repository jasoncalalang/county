/** The React key of a line of an order, a quote or a report: what it names, else its position. */
export function lineKey(line: { sellingUnitId?: number }, index: number): number {
  return line.sellingUnitId ?? index;
}
