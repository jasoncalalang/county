import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import {
  errorLabel,
  importBody,
  importErrors,
  importFailure,
  importPath,
  importedMessage,
  newDraft,
  readProductRows,
  readResellerRows,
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

const product = (name: string, unit = "pack", price = 120, minOrderQuantity = 0) => ({ name, unit, price, active: true, minOrderQuantity });

describe("the first line of a products file", () => {
  it("names the columns in any order and case, minimum left out or not", () => {
    const rows = [product("Hamonado")];
    expect(readProductRows("name,unit,price,minimum\r\nHamonado,pack,120,\r\n")).toEqual({ ok: true, rows, lines: [2] });
    expect(readProductRows(" Price ,NAME,Unit\r\n120,Hamonado,pack\r\n")).toEqual({ ok: true, rows, lines: [2] });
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
    expect(readProductRows(text)).toEqual({ ok: false, count: 0, message: PRODUCT_COLUMNS, errors: [] });
  });
});

describe("readProductRows", () => {
  it("reads the unit in any case, the price as a person writes it and the minimum for its unit", () => {
    const text = 'name,unit,price,minimum\r\n Hamonado , KG ,"₱1,200.50",1.5\r\nEmbutido,Pc,60,3\r\nTocino,pack,95.5,0\r\n';
    expect(readProductRows(text)).toEqual({
      ok: true,
      rows: [product("Hamonado", "kg", 1200.5, 1.5), product("Embutido", "pc", 60, 3), product("Tocino", "pack", 95.5, 0)],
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
    expect(readProductRows(text)).toEqual({
      ok: false,
      count: 4,
      errors: [
        { line: 3, column: "Name", message: NAME },
        { line: 3, column: "Unit", message: "Use pack, kg or pc" },
        { line: 3, column: "Price", message: PRICE },
        { line: 4, column: "Name", message: NAME },
        { line: 4, column: "Price", message: PRICE },
        { line: 4, column: "Minimum", message: "Enter a whole number from 0 to 9999" },
        { line: 5, column: "Minimum", message: "Enter a number from 0 to 9999, with up to 3 decimals" },
      ],
    });
  });

  it("refuses a line with more cells than the first, such as a price whose comma has no quotes", () => {
    expect(readProductRows("name,unit,price\nHamonado,pack,1,200.50\n")).toEqual({
      ok: false,
      count: 1,
      errors: [{ line: 2, message: "More cells than the first line: put a value that has a comma in double quotes" }],
    });
  });

  it("reads the cells missing at the end of a line as empty", () => {
    expect(readProductRows("name,unit,price,minimum\nHamonado,pack,120\n")).toMatchObject({ ok: true, rows: [product("Hamonado")] });
    expect(readProductRows("name,unit,price\nHamonado,pack\n")).toMatchObject({ ok: false, errors: [{ line: 2, column: "Price", message: PRICE }] });
  });

  it("counts lines as the file has them, over blank lines and line breaks in quotes", () => {
    const text = 'name,unit,price\r\n\r\n"Ham\r\nonado",pack,120\r\nEmbutido,pack,0\r\n';
    expect(readProductRows(text)).toMatchObject({ ok: false, count: 2, errors: [{ line: 5, column: "Price", message: PRICE }] });
  });

  it("refuses no rows, and 501", () => {
    const rows = (count: number) => "name,unit,price\n" + "Ham,pack,1\n".repeat(count);
    expect(readProductRows(rows(0))).toEqual({ ok: false, count: 0, message: NO_ROWS, errors: [] });
    expect(readProductRows(rows(501))).toEqual({ ok: false, count: 0, message: MOST, errors: [] });
    expect(readProductRows(rows(500))).toMatchObject({ ok: true });
  });

  it("passes on why the file cannot be read at all", () => {
    expect(readProductRows('name,unit,price\n"Ham,pack,1\n')).toEqual({ ok: false, count: 0, message: "Line 2 has a quote that is never closed", errors: [] });
  });

  it("keeps a formula as the text it is", () => {
    expect(readProductRows("name,unit,price\n=1+1,pack,1\n")).toMatchObject({ ok: true, rows: [{ name: "=1+1" }] });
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
    expect(readProductRows(templateCsv("products"))).toEqual({ ok: true, rows: [product("Hamonado", "pack", 120, 5)], lines: [2] });
    expect(readResellerRows(templateCsv("resellers"))).toEqual({ ok: true, rows: [{ name: "Aling Rosa", mobile: "0917 123 4567" }], lines: [2] });
  });

  it("is saved under a name of its kind", () => {
    expect(templateFilename("products")).toBe("county-products-template.csv");
    expect(templateFilename("resellers")).toBe("county-resellers-template.csv");
  });
});
