import { describe, expect, it } from "vitest";
import { lineKey } from "./lines";

// Plan PI9, W14: a product can be on an order by the Case and by the Pack, so its id no longer
// tells two lines apart.

const line = (productId: number, sellingUnitId?: number) => ({ productId, sellingUnitId });
const keys = (lines: { sellingUnitId?: number }[]) => lines.map(lineKey);

describe("lineKey", () => {
  it("is the selling unit of the line, so Case and Pack of one product have a key each", () => {
    expect(keys([line(3, 11), line(3, 12), line(4, 7)])).toEqual([11, 12, 7]);
  });

  it("is the position when an API from before selling units names none", () => {
    expect(keys([line(3), line(4)])).toEqual([0, 1]);
  });
});
