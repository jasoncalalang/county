import { describe, expect, it, vi } from "vitest";
import type { ProductInput, UnitView } from "../api-types";
import { ApiError } from "./api";
import {
  errorLabel,
  forAnotherBranch,
  importBody,
  importErrors,
  importFailure,
  importPath,
  importReader,
  importedMessage,
  newDraft,
  readImportFile,
  readProductRows,
  readResellerRows,
  refusedImport,
  rowCount,
  templateCsv,
  templateFilename,
} from "./import";

// Plan PI8, IM1 to IM5: what a file of products or resellers becomes, what is wrong on which
// line, and what an attempt to import it sends and says.

const PRODUCT_COLUMNS = "Name these columns on the first line, once each: name, unit, price, minimum (minimum may be left out)";
const RESELLER_COLUMNS = "Name these columns on the first line, once each: name, mobile";
const NAME = "Use 1 to 80 characters.";
const PRICE = "Enter a price above ₱0.00.";
const NO_ROWS = "The file has no rows under its first line";
const MOST = "Use at most 500 rows in a file";

const PACK = 1;
const KG = 2;
const TRAY = 3;
const units: UnitView[] = [
  { id: KG, name: "kg", fractional: true, active: true },
  { id: PACK, name: "pack", fractional: false, active: true },
  { id: TRAY, name: "Tray", fractional: false, active: true },
  { id: 4, name: "Sack", fractional: true, active: false },
];
const UNIT = "Use one of your units: kg, pack, Tray";

const product = (name: string, unitId = PACK, price = 120, minOrderQuantity = 0): ProductInput => ({ name, unitId, price, active: true, minOrderQuantity });

describe("the first line of a products file", () => {
  it("names the columns in any order and case, minimum left out or not", () => {
    const rows = [product("Hamonado")];
    expect(readProductRows("name,unit,price,minimum\r\nHamonado,pack,120,\r\n", units)).toEqual({ ok: true, rows, lines: [2] });
    expect(readProductRows(" Price ,NAME,Unit\r\n120,Hamonado,pack\r\n", units)).toEqual({ ok: true, rows, lines: [2] });
  });

  it.each([
    ["an unknown column", "name,unit,price,active\r\nHamonado,pack,120,no"],
    ["a missing column", "name,price\r\nHamonado,120"],
    ["a repeated column", "name,unit,price,Name\r\nHamonado,pack,120,Ham"],
    ["an empty column", "name,unit,price,\r\nHamonado,pack,120,"],
    ["no header", "Hamonado,pack,120\r\nEmbutido,pack,60"],
    ["a semicolon file", "name;unit;price\r\nHamonado;pack;120"],
    ["nothing", ""],
  ])("is refused with the columns to use for %s", (_name, text) => {
    expect(readProductRows(text, units)).toEqual({ ok: false, count: 0, message: PRODUCT_COLUMNS, errors: [] });
  });
});

describe("readProductRows", () => {
  it("reads the unit in any case, the price as a person writes it and the minimum for its unit", () => {
    const text = 'name,unit,price,minimum\r\n Hamonado , KG ,"₱1,200.50",1.5\r\nEmbutido,tray,60,3\r\nTocino,pack,95.5,0\r\n';
    expect(readProductRows(text, units)).toEqual({
      ok: true,
      rows: [product("Hamonado", KG, 1200.5, 1.5), product("Embutido", TRAY, 60, 3), product("Tocino", PACK, 95.5, 0)],
      lines: [2, 3, 4],
    });
  });

  it("names every bad cell by its line and column, and counts the rows", () => {
    const text = [
      "name,unit,price,minimum",
      "Hamonado,pack,120,",
      ",box,0,x",
      `${"x".repeat(81)},pack,1.005,0.5`,
      "Longganisa,kg,95,1.0005",
    ].join("\n");
    expect(readProductRows(text, units)).toEqual({
      ok: false,
      count: 4,
      errors: [
        { line: 3, column: "Name", message: NAME },
        { line: 3, column: "Unit", message: UNIT },
        { line: 3, column: "Price", message: PRICE },
        { line: 4, column: "Name", message: NAME },
        { line: 4, column: "Price", message: PRICE },
        { line: 4, column: "Minimum", message: "Enter a whole number from 0 to 9999" },
        { line: 5, column: "Minimum", message: "Enter a number from 0 to 9999, with up to 3 decimals" },
      ],
    });
  });

  it("finds a unit of the business by its name in any case, and sends its id", () => {
    for (const cell of ["Tray", "tray", " TRAY "]) {
      expect(readProductRows(`name,unit,price\nEggs,${cell},210\n`, units)).toEqual({ ok: true, rows: [product("Eggs", TRAY, 210)], lines: [2] });
    }
  });

  it("refuses an unknown or a retired unit with the units to use, and does not repeat the cell", () => {
    for (const cell of ["Crate", "Sack", "", "=1+1"]) {
      expect(readProductRows(`name,unit,price,minimum\nEggs,${cell},210,1.5\n`, units), cell).toEqual({
        ok: false,
        count: 1,
        errors: [{ line: 2, column: "Unit", message: UNIT }],
      });
    }
  });

  it("refuses a name that is two of the units once case is ignored: it cannot tell which", () => {
    const twins: UnitView[] = [
      { id: 7, name: "\u00c9tui", fractional: false, active: true },
      { id: 8, name: "\u00e9tui", fractional: true, active: true },
    ];
    expect(readProductRows("name,unit,price\nEggs,\u00c9TUI,210\n", twins)).toEqual({
      ok: false,
      count: 1,
      errors: [{ line: 2, column: "Unit", message: "Use one of your units: \u00c9tui, \u00e9tui" }],
    });
  });

  it("takes a minimum of 1.5 for a unit that takes fractions, and refuses it for one that does not", () => {
    expect(readProductRows("name,unit,price,minimum\nRice,kg,60,1.5\n", units)).toMatchObject({ ok: true, rows: [{ unitId: KG, minOrderQuantity: 1.5 }] });
    expect(readProductRows("name,unit,price,minimum\nEggs,Tray,210,1.5\n", units)).toMatchObject({
      ok: false,
      errors: [{ line: 2, column: "Minimum", message: "Enter a whole number from 0 to 9999" }],
    });
  });

  it("refuses a line with more cells than the first, such as a price whose comma has no quotes", () => {
    expect(readProductRows("name,unit,price\nHamonado,pack,1,200.50\n", units)).toEqual({
      ok: false,
      count: 1,
      errors: [{ line: 2, message: "More cells than the first line: put a value that has a comma in double quotes" }],
    });
  });

  it("reads the cells missing at the end of a line as empty", () => {
    expect(readProductRows("name,unit,price,minimum\nHamonado,pack,120\n", units)).toMatchObject({ ok: true, rows: [product("Hamonado")] });
    expect(readProductRows("name,unit,price\nHamonado,pack\n", units)).toMatchObject({ ok: false, errors: [{ line: 2, column: "Price", message: PRICE }] });
  });

  it("counts lines as the file has them, over blank lines and line breaks in quotes", () => {
    const text = 'name,unit,price\r\n\r\n"Ham\r\nonado",pack,120\r\nEmbutido,pack,0\r\n';
    expect(readProductRows(text, units)).toMatchObject({ ok: false, count: 2, errors: [{ line: 5, column: "Price", message: PRICE }] });
  });

  it("refuses no rows, and 501", () => {
    const rows = (count: number) => "name,unit,price\n" + "Ham,pack,1\n".repeat(count);
    expect(readProductRows(rows(0), units)).toEqual({ ok: false, count: 0, message: NO_ROWS, errors: [] });
    expect(readProductRows(rows(501), units)).toEqual({ ok: false, count: 0, message: MOST, errors: [] });
    expect(readProductRows(rows(500), units)).toMatchObject({ ok: true });
  });

  it("passes on why the file cannot be read at all", () => {
    expect(readProductRows('name,unit,price\n"Ham,pack,1\n', units)).toEqual({ ok: false, count: 0, message: "Line 2 has a quote that is never closed", errors: [] });
  });

  it("keeps a formula as the text it is", () => {
    expect(readProductRows("name,unit,price\n=1+1,pack,1\n", units)).toMatchObject({ ok: true, rows: [{ name: "=1+1" }] });
  });
});

describe("readResellerRows", () => {
  it("reads the name trimmed and the mobile as typed, for the API to judge", () => {
    expect(readResellerRows("Mobile,Name\r\n0917 123 4567, Aling Rosa \r\n6.39171E+11,Ben\r\n")).toEqual({
      ok: true,
      rows: [
        { name: "Aling Rosa", mobile: "0917 123 4567" },
        { name: "Ben", mobile: "6.39171E+11" },
      ],
      lines: [2, 3],
    });
  });

  it("names a bad name and an empty mobile by their line", () => {
    expect(readResellerRows(`name,mobile\n,09171234567\n${"x".repeat(81)}, \n`)).toEqual({
      ok: false,
      count: 2,
      errors: [
        { line: 2, column: "Name", message: NAME },
        { line: 3, column: "Name", message: NAME },
        { line: 3, column: "Mobile", message: "Enter a Philippine mobile number" },
      ],
    });
  });

  it("refuses any other first line with its own columns, and a file with no rows", () => {
    expect(readResellerRows("name,mobile,status\nRosa,0917,active")).toEqual({ ok: false, count: 0, message: RESELLER_COLUMNS, errors: [] });
    expect(readResellerRows("name,mobile\n")).toEqual({ ok: false, count: 0, message: NO_ROWS, errors: [] });
  });
});

describe("a draft", () => {
  it("has one key for the file, which every attempt sends", () => {
    const newKey = vi.fn(() => "0b0f7f0e-0000-4000-8000-000000000001");
    const draft = newDraft({ rows: [product("Hamonado")], lines: [2] }, newKey);
    const body = { idempotencyKey: "0b0f7f0e-0000-4000-8000-000000000001", rows: [product("Hamonado")] };
    expect(importBody(draft)).toEqual(body);
    expect(importBody(draft)).toEqual(body);
    expect(newKey).toHaveBeenCalledTimes(1);
  });

  // Plan PI15, B-W3
  it("names the branch its resellers are put at, and nothing for products", () => {
    const draft = newDraft({ rows: [product("Hamonado")], lines: [2] }, () => "k1");
    expect(importBody(draft, { branchId: 4 })).toEqual({ idempotencyKey: "k1", branchId: 4, rows: draft.rows });
    expect(Object.keys(importBody(draft))).toEqual(["idempotencyKey", "rows"]);
  });

  // The API answers a key with what it created, wherever that was.
  it("is another import once another branch is chosen", () => {
    const draft = newDraft({ rows: [product("Hamonado")], lines: [2] }, () => "k1");
    const chosen = { count: 1, draft, errors: [], message: "Could not import, try again" };
    expect(forAnotherBranch(chosen, () => "k2")).toEqual({ ...chosen, draft: { ...draft, key: "k2" }, message: undefined });
    const wrong = { count: 1, draft: null, errors: [{ line: 2, message: "Wrong" }] };
    expect(forAnotherBranch(wrong, () => "k2")).toEqual(wrong);
  });

  it("goes to the address of its kind, which names nothing of the file", () => {
    expect(importPath("products")).toBe("/imports/products");
    expect(importPath("resellers")).toBe("/imports/resellers");
  });
});

describe("importErrors", () => {
  const lines = [2, 3, 4, 5, 9, 10, 11, 12, 13, 14, 15];

  it("reads a row's field as the file's line and column, in the order of the file", () => {
    const fields = {
      "rows[10].name": "An active product already has this name",
      "rows[3].price": "must be greater than 0",
      "rows[4].minOrderQuantity": "Use 0 or more",
      "rows[1].mobile": "Another reseller already has this number",
      "rows[1].name": "must not be blank",
      "rows[0].unit": "must match",
    };
    expect(importErrors(fields, lines)).toEqual({
      errors: [
        { line: 2, column: "Unit", message: "must match" },
        { line: 3, column: "Name", message: "must not be blank" },
        { line: 3, column: "Mobile", message: "Another reseller already has this number" },
        { line: 5, column: "Price", message: "must be greater than 0" },
        { line: 9, column: "Minimum", message: "Use 0 or more" },
        { line: 15, column: "Name", message: "An active product already has this name" },
      ],
    });
  });

  it("shows a refused unit in the Unit column, as this API release or the one before names it", () => {
    expect(importErrors({ "rows[3].unitId": "This unit is retired", "rows[0].unit": "must match" }, lines)).toEqual({
      errors: [
        { line: 2, column: "Unit", message: "must match" },
        { line: 5, column: "Unit", message: "This unit is retired" },
      ],
    });
  });

  it("gives anything else as the message of the whole file", () => {
    expect(importErrors({ rows: "Send 1 to 500 rows" }, lines)).toEqual({ errors: [], message: "Send 1 to 500 rows" });
    expect(importErrors({ idempotencyKey: "must not be null" }, lines)).toEqual({ errors: [], message: "must not be null" });
    expect(importErrors({ "rows[99].name": "must not be blank" }, lines)).toEqual({ errors: [], message: "must not be blank" });
    expect(importErrors({ "rows[0].other": "no" }, lines)).toEqual({ errors: [], message: "no" });
  });
});

describe("importFailure", () => {
  const failure = (status: number, detail = "x") => importFailure(new ApiError({ status, detail }));

  it("says what happened, and nothing on a 401", () => {
    expect(failure(403, "Only the owner can do this")).toBe("Only the owner can do this");
    expect(failure(409, "A record with those details already exists")).toBe("A row was added somewhere else just now. Import again to see which");
    expect(failure(413)).toBe("The file is larger than 1 MB");
    expect(failure(401)).toBeNull();
  });

  it("is try again for an older API's 404, a refusal with no field and a lost connection", () => {
    for (const status of [404, 422, 500]) expect(failure(status)).toBe("Could not import, try again");
    expect(importFailure(new TypeError("Failed to fetch"))).toBe("Could not import, try again");
  });
});

describe("readImportFile", () => {
  const KEY = "0b0f7f0e-0000-4000-8000-000000000002";
  const file = (text: string | Uint8Array) => {
    const bytes = typeof text === "string" ? new TextEncoder().encode(text) : text;
    return { size: bytes.length, arrayBuffer: async () => bytes.slice().buffer };
  };

  it("makes a file of its kind a draft with a new key", async () => {
    const newKey = vi.fn(() => KEY);
    expect(await readImportFile(file("name,unit,price\n\nHamonado,pack,120\n"), "products", newKey, units)).toEqual({
      count: 1,
      draft: { key: KEY, rows: [product("Hamonado")], lines: [3] },
      errors: [],
    });
    expect(await readImportFile(file("name,mobile\nBen,0917"), "resellers", newKey)).toMatchObject({ draft: { rows: [{ name: "Ben", mobile: "0917" }] } });
    expect(newKey).toHaveBeenCalledTimes(2);
  });

  it("makes no draft of a file with a wrong line, or that is not UTF-8", async () => {
    const newKey = vi.fn(() => KEY);
    expect(await readImportFile(file("name,unit,price\nHamonado,pack,free\nTocino,kg,1\n"), "products", newKey, units)).toEqual({
      count: 2,
      draft: null,
      errors: [{ line: 2, column: "Price", message: PRICE }],
    });
    expect(await readImportFile(file(new Uint8Array([0x6e, 0xf1])), "products", newKey, units)).toEqual({
      count: 0,
      draft: null,
      errors: [],
      message: "Save the file as CSV UTF-8 (Comma delimited) and try again",
    });
    expect(newKey).not.toHaveBeenCalled();
  });

  it("refuses a large file by its size, before it reads a byte", async () => {
    const arrayBuffer = vi.fn(async () => new ArrayBuffer(0));
    expect(await readImportFile({ size: 1_000_001, arrayBuffer }, "products", () => KEY, units)).toMatchObject({ draft: null, message: "The file is larger than 1 MB" });
    expect(arrayBuffer).not.toHaveBeenCalled();
  });

  it("says so when the browser cannot read the file, such as one moved since it was chosen", async () => {
    const gone = { size: 10, arrayBuffer: () => Promise.reject(new DOMException("gone", "NotFoundError")) };
    expect(await readImportFile(gone, "products", () => KEY, units)).toMatchObject({ draft: null, message: "Could not read the file, choose it again" });
  });
});

// An import has no undo, so the rows on the screen are always those of the file chosen last.
describe("importReader", () => {
  const KEY = "0b0f7f0e-0000-4000-8000-000000000003";
  const reader = () => importReader("products", () => KEY);
  /** A file of one product whose read ends when the test says so. */
  const pending = (name: string) => {
    const { promise, resolve, reject } = Promise.withResolvers<ArrayBuffer>();
    const bytes = new TextEncoder().encode(`name,unit,price\n${name},pack,120\n`);
    return { file: { size: bytes.length, arrayBuffer: () => promise }, end: () => resolve(bytes.slice().buffer), fail: () => reject(new DOMException("gone", "NotFoundError")) };
  };
  const draftOf = (name: string) => ({ count: 1, draft: { key: KEY, rows: [product(name)], lines: [2] }, errors: [] });

  it("reads one file after another", async () => {
    const { read } = reader();
    for (const name of ["Hamonado", "Tocino"]) {
      const { file, end } = pending(name);
      end();
      expect(await read(file, units)).toEqual(draftOf(name));
    }
  });

  it("answers null for a file whose read ends after a later one was chosen, before or after that one is read", async () => {
    for (const order of ["slow file last", "slow file first"]) {
      const { read } = reader();
      const [slow, late] = [pending("Hamonado"), pending("Tocino")];
      const [first, second] = [read(slow.file, units), read(late.file, units)];
      for (const each of order === "slow file last" ? [late, slow] : [slow, late]) each.end();
      expect(await first, order).toBeNull();
      expect(await second, order).toEqual(draftOf("Tocino"));
    }
  });

  it("answers null for a file dropped before it was read, and reads the next one", async () => {
    const { read, forget } = reader();
    const [dropped, next] = [pending("Hamonado"), pending("Tocino")];
    const first = read(dropped.file, units);
    forget();
    dropped.end();
    expect(await first).toBeNull();
    next.end();
    expect(await read(next.file, units)).toEqual(draftOf("Tocino"));
  });

  it("says nothing of a dropped file the browser could not read", async () => {
    const { read, forget } = reader();
    const gone = pending("Hamonado");
    const first = read(gone.file, units);
    forget();
    gone.fail();
    expect(await first).toBeNull();
  });
});

describe("refusedImport", () => {
  const chosen = { count: 2, draft: { key: "k", rows: [product("Hamonado"), product("Tocino")], lines: [2, 4] }, errors: [] };

  it("drops the draft when the API named a line, for the file has to change", () => {
    const refusal = new ApiError({ status: 422, errors: { "rows[1].name": "An active product already has this name" } });
    expect(refusedImport(chosen, refusal)).toEqual({ count: 2, draft: null, errors: [{ line: 4, column: "Name", message: "An active product already has this name" }] });
  });

  it("keeps the draft and its key when no line is named, so that a second try is the same import", () => {
    expect(refusedImport(chosen, new ApiError({ status: 500 }))).toEqual({ ...chosen, message: "Could not import, try again" });
    expect(refusedImport({ ...chosen, message: "Could not import, try again" }, new ApiError({ status: 413 }))).toEqual({ ...chosen, message: "The file is larger than 1 MB" });
    expect(refusedImport(chosen, new ApiError({ status: 422, errors: { rows: "Send 1 to 500 rows" } }))).toEqual({ ...chosen, message: "Send 1 to 500 rows" });
  });

  it("says nothing on a 401, already on the way to sign-in", () => {
    expect(refusedImport(chosen, new ApiError({ status: 401 }))).toEqual(chosen);
  });
});

describe("what the screen says", () => {
  it("names an error's line, and its column when it has one", () => {
    expect(errorLabel({ line: 3, column: "Price", message: PRICE })).toBe("Line 3, Price");
    expect(errorLabel({ line: 3, message: "More cells" })).toBe("Line 3");
  });

  it("counts rows and what was created in the singular and the plural", () => {
    expect([rowCount(1), rowCount(3)]).toEqual(["1 row", "3 rows"]);
    expect(importedMessage("products", 3)).toBe("Imported 3 products");
    expect(importedMessage("products", 1)).toBe("Imported 1 product");
    expect(importedMessage("resellers", 2)).toBe("Imported 2 resellers");
    expect(importedMessage("resellers", 1)).toBe("Imported 1 reseller");
  });
});

describe("templateCsv", () => {
  it("is the columns and one example, as a spreadsheet saves CSV UTF-8, and reads back", () => {
    expect(templateCsv("products")).toBe("\uFEFFname,unit,price,minimum\r\nHamonado,pack,120.00,5\r\n");
    expect(templateCsv("resellers")).toBe("\uFEFFname,mobile\r\nAling Rosa,0917 123 4567\r\n");
    expect(readProductRows(templateCsv("products"), units)).toEqual({ ok: true, rows: [product("Hamonado", PACK, 120, 5)], lines: [2] });
    expect(readResellerRows(templateCsv("resellers"))).toEqual({ ok: true, rows: [{ name: "Aling Rosa", mobile: "0917 123 4567" }], lines: [2] });
  });

  it("is saved under a name of its kind", () => {
    expect(templateFilename("products")).toBe("county-products-template.csv");
    expect(templateFilename("resellers")).toBe("county-resellers-template.csv");
  });
});
