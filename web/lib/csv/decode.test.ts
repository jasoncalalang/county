import { describe, expect, it } from "vitest";
import { decodeCsv } from "./decode";

// Plan PI8, CS3 (A12, A24): only UTF-8, strictly, and never more than 1 MB of it.

const NOT_UTF8 = "Save the file as CSV UTF-8 (Comma delimited) and try again";
const TOO_LARGE = "The file is larger than 1 MB";

describe("decodeCsv", () => {
  it("reads UTF-8 with and without the byte order mark", () => {
    const plain = new TextEncoder().encode("Niño's Ñame,₱1");
    expect(decodeCsv(plain)).toEqual({ text: "Niño's Ñame,₱1" });
    expect(decodeCsv(new Uint8Array([0xef, 0xbb, 0xbf, ...plain]))).toEqual({ text: "Niño's Ñame,₱1" });
  });

  it("refuses a Windows-1252 file rather than garble its names", () => {
    expect(decodeCsv(new Uint8Array([0x4e, 0x69, 0xf1, 0x6f]))).toEqual({ error: NOT_UTF8 });
  });

  it("refuses UTF-16, which some spreadsheets save as text", () => {
    expect(decodeCsv(new Uint8Array([0xff, 0xfe, 0x61, 0x00]))).toEqual({ error: NOT_UTF8 });
  });

  it("reads 1 000 000 bytes and refuses one more before decoding", () => {
    const most = decodeCsv(new Uint8Array(1_000_000).fill(0x61));
    expect("text" in most && most.text.length).toBe(1_000_000);
    // Not UTF-8 either, so the size is what refused it.
    expect(decodeCsv(new Uint8Array(1_000_001).fill(0xf1))).toEqual({ error: TOO_LARGE });
  });
});
