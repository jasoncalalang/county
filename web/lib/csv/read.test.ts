import { describe, expect, it } from "vitest";
import { readCsv } from "./read";

// Plan PI8, CS1 and CS2: the CSV reader. Line endings are written out, never kept in a file: a
// checkout on Windows would rewrite them.

const cells = (text: string) => {
  const read = readCsv(text);
  if ("error" in read) throw new Error(read.error);
  return read.records.map((record) => record.cells);
};

const error = (text: string) => {
  const read = readCsv(text);
  return "error" in read ? read.error : null;
};

describe("readCsv", () => {
  it("reads plain rows, with empty cells and spaces kept", () => {
    expect(cells("name,unit\nHamonado,pack\n, kg \n")).toEqual([
      ["name", "unit"],
      ["Hamonado", "pack"],
      ["", " kg "],
    ]);
  });

  it("reads quoted cells with a comma, a doubled quote and a line break", () => {
    expect(cells('"a,b","say ""hi""","two\r\nlines",""\n"x",y')).toEqual([
      ["a,b", 'say "hi"', "two\r\nlines", ""],
      ["x", "y"],
    ]);
  });

  it("keeps a quote inside a cell that does not start with one", () => {
    expect(cells('12" pan,1\n')).toEqual([['12" pan', "1"]]);
  });

  it.each([
    ["CRLF", "\r\n"],
    ["LF", "\n"],
    ["CR", "\r"],
  ])("ends a record at %s", (_name, end) => {
    expect(cells(`a,b${end}c,d${end}`)).toEqual([["a", "b"], ["c", "d"]]);
    expect(cells(`a,b${end}c,d`)).toEqual([["a", "b"], ["c", "d"]]);
    expect(cells(`a,"b"${end}"c",d${end}`)).toEqual([["a", "b"], ["c", "d"]]);
  });

  it("drops a leading byte order mark, also before a quote", () => {
    expect(cells("\uFEFFname\nÑ")).toEqual([["name"], ["Ñ"]]);
    expect(cells('\uFEFF"name"\n')).toEqual([["name"]]);
  });

  it("skips blank lines and gives each record the line it starts on", () => {
    expect(readCsv('\r\na\r\n\r\n"b\r\nb"\r\n\r\nc\r\n\r\n')).toEqual({
      records: [
        { line: 2, cells: ["a"] },
        { line: 4, cells: ["b\r\nb"] },
        { line: 7, cells: ["c"] },
      ],
    });
  });

  it("keeps a record of one quoted empty cell", () => {
    expect(cells('a\n""\n')).toEqual([["a"], [""]]);
  });

  it("reads an empty file as no records", () => {
    expect(readCsv("")).toEqual({ records: [] });
    expect(readCsv("\uFEFF\r\n")).toEqual({ records: [] });
  });

  it("refuses a quote that is never closed, by the line it opens on", () => {
    expect(error('a\n"b\nc\nd')).toBe("Line 2 has a quote that is never closed");
  });

  it("refuses text after a closing quote", () => {
    expect(error('a\n"b"c,d')).toBe("Line 2 has text after a closing quote");
    expect(error('"b" ,d')).toBe("Line 1 has text after a closing quote");
  });

  it("refuses a NUL, in a cell and in a quoted one", () => {
    expect(error("a\nb\0c")).toBe("Line 2 has a character that cannot be stored");
    expect(error('a\n"b\0c"')).toBe("Line 2 has a character that cannot be stored");
  });

  it("reads 501 records and refuses 502", () => {
    expect(cells("a\n".repeat(501))).toHaveLength(501);
    expect(error("a\n".repeat(502))).toBe("Use at most 500 rows in a file");
    expect(error("a\n".repeat(501) + "b")).toBe("Use at most 500 rows in a file");
  });

  it("reads 20 columns and refuses 21", () => {
    expect(cells(`a\n${",".repeat(19)}`)[1]).toHaveLength(20);
    expect(error(`a\n${",".repeat(20)}`)).toBe("Line 2 has more than 20 columns");
  });

  it("reads a cell of 1000 characters and refuses 1001, quoted or not", () => {
    expect(cells("x".repeat(1000))[0][0]).toHaveLength(1000);
    expect(error("x".repeat(1001))).toBe("Line 1 has a cell of more than 1000 characters");
    expect(cells(`"${"x".repeat(1000)}"`)[0][0]).toHaveLength(1000);
    expect(error(`"${"x".repeat(1001)}"`)).toBe("Line 1 has a cell of more than 1000 characters");
  });

  it("never repeats a cell in a refusal", () => {
    expect(error('name\n"Aling Rosa"0917')).not.toMatch(/Rosa|0917/);
  });
});
