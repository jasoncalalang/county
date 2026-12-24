import { describe, expect, it } from "vitest";
import { REVOKE_AFTER_MS, saveFile, type SaveTools } from "./save-file";

/** Tools that write down each call; the timer runs only when the test runs it. */
function recorder() {
  const calls: string[] = [];
  const timers: { run: () => void; ms: number }[] = [];
  const blobs: Blob[] = [];
  const tools: SaveTools = {
    createUrl(blob) {
      blobs.push(blob);
      calls.push("create");
      return `blob:${blobs.length}`;
    },
    revokeUrl: (url) => calls.push(`revoke ${url}`),
    click: (url, filename) => calls.push(`click ${url} ${filename}`),
    later: (run, ms) => timers.push({ run, ms }),
  };
  return { calls, timers, blobs, tools };
}

const file = new Blob(["number,total\n1,120.00\n"], { type: "text/csv" });

describe("saveFile (plan SF1)", () => {
  it("makes one URL from the blob, then clicks once with it and the file name (S1)", () => {
    const { calls, blobs, tools } = recorder();
    saveFile(tools, file, "orders.csv");
    expect(blobs).toEqual([file]);
    expect(blobs[0]).toBe(file);
    expect(calls.slice(0, 2)).toEqual(["create", "click blob:1 orders.csv"]);
    expect(calls.filter((call) => call.startsWith("click"))).toHaveLength(1);
  });

  it("leaves the URL live after the click, until the timer runs (S2)", () => {
    const { calls, tools } = recorder();
    saveFile(tools, file, "orders.csv");
    expect(calls).toContain("click blob:1 orders.csv");
    expect(calls).not.toContain("revoke blob:1");
  });

  it("revokes the URL once, 40 seconds after the click (S3)", () => {
    const { calls, timers, tools } = recorder();
    saveFile(tools, file, "orders.csv");
    expect(timers.map(({ ms }) => ms)).toEqual([40_000]);
    expect(REVOKE_AFTER_MS).toBe(40_000);
    timers[0].run();
    expect(calls.filter((call) => call.startsWith("revoke"))).toEqual(["revoke blob:1"]);
  });
});
