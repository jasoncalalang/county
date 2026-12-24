import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, request, type Method, type Transport } from "./api";
import { downloadFile } from "./download";

// Plan PI8, W1: a download is a fetch with the bearer token and accept: text/csv, retried once
// with a fresh token after a 401. Tokens here are obviously fake strings.

const OLD = "fake-token-old";
const FRESH = "fake-token-fresh";
const CSV = "\uFEFF\"Order\"\r\n";

interface Sent {
  token: string | undefined;
  method: Method;
  path: string;
  accept: string | undefined;
}

function transport(responses: Response[]) {
  const sent: Sent[] = [];
  const calls = { getSession: 0, signOut: [] as { redirectTo: string }[] };
  const fake: Transport = {
    request: async (token, method, path, _body, accept?: string) => {
      sent.push({ token, method, path, accept });
      const next = responses[sent.length - 1];
      if (!next) throw new Error("unexpected extra request");
      return next;
    },
    getSession: async () => {
      calls.getSession += 1;
      return { idToken: FRESH };
    },
    signOut: async (options) => {
      calls.signOut.push(options);
    },
  };
  return { fake, sent, calls };
}

function csv(status = 200): Response {
  return new Response(CSV, { status, headers: { "content-type": "text/csv; charset=utf-8" } });
}

function problem(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/problem+json" } });
}

/** The blob's text with its byte order mark kept: Blob.text() drops a leading mark. */
async function text(blob: Blob): Promise<string> {
  return new TextDecoder("utf-8", { ignoreBOM: true }).decode(await blob.arrayBuffer());
}

async function rejection(call: Promise<unknown>): Promise<ApiError> {
  try {
    await call;
  } catch (error) {
    return error as ApiError;
  }
  return expect.unreachable("expected the download to reject");
}

afterEach(() => vi.unstubAllGlobals());

const PATH = "/exports/orders?from=2026-12-01&to=2026-12-31";

describe("downloadFile", () => {
  it("asks for CSV with the token and answers the file as a blob", async () => {
    const { fake, sent } = transport([csv()]);
    const blob = await downloadFile(fake, OLD, PATH);
    expect(await text(blob)).toBe(CSV);
    expect(sent).toEqual([{ token: OLD, method: "GET", path: PATH, accept: "text/csv" }]);
  });

  it("sends the bearer token and accept: text/csv to /api, with no store", async () => {
    const fetch = vi.fn(async () => csv());
    vi.stubGlobal("fetch", fetch);
    const signOut = vi.fn();
    await downloadFile({ request, getSession: async () => null, signOut }, OLD, PATH);
    expect(fetch).toHaveBeenCalledTimes(1);
    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe(`/api${PATH}`);
    expect(init.method).toBe("GET");
    expect(init.cache).toBe("no-store");
    expect(init.headers).toEqual({ accept: "text/csv", authorization: `Bearer ${OLD}` });
  });

  it("tries once more with a fresh token after a 401", async () => {
    const { fake, sent, calls } = transport([new Response(null, { status: 401 }), csv()]);
    expect(await text(await downloadFile(fake, OLD, PATH))).toBe(CSV);
    expect(sent.map((s) => s.token)).toEqual([OLD, FRESH]);
    expect(sent.map((s) => s.accept)).toEqual(["text/csv", "text/csv"]);
    expect(calls.getSession).toBe(1);
    expect(calls.signOut).toEqual([]);
  });

  it("signs out when the fresh token is refused too", async () => {
    const { fake, calls } = transport([new Response(null, { status: 401 }), new Response(null, { status: 401 })]);
    const error = await rejection(downloadFile(fake, OLD, PATH));
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(401);
    expect(calls.signOut).toEqual([{ redirectTo: "/?reason=expired" }]);
  });

  it("throws an ApiError with the fields on a 422", async () => {
    const { fake } = transport([
      problem(422, {
        type: "about:blank",
        title: "Unprocessable Content",
        status: 422,
        detail: "Check the submitted fields",
        errors: { to: "Use a period of at most 366 days" },
      }),
    ]);
    const error = await rejection(downloadFile(fake, OLD, PATH));
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(422);
    expect(error.fields).toEqual({ to: "Use a period of at most 366 days" });
  });

  it("throws an ApiError with the status when a refusal has no JSON body", async () => {
    const { fake } = transport([new Response("Not Found", { status: 404 })]);
    const error = await rejection(downloadFile(fake, OLD, PATH));
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(404);
  });
});
