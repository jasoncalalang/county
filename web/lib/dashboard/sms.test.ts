import { describe, expect, it, vi } from "vitest";
import type { SmsView } from "../api-types";
import { ApiError } from "./api";
import { apiKeyProblem, connectSms, disconnectSms, readSms, readSmsForm, senderNameProblem, SMS_NOTES, smsFailure, smsText } from "./sms";

// Plan PI19, E-W1: the business's Semaphore account on Settings.

// Made here, so that no file holds what looks like a key.
const KEY = "a1".repeat(16);

const answering = (body: unknown) => vi.fn().mockResolvedValue(body);
const refusing = (error: unknown) => vi.fn().mockRejectedValue(error);
const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });

const KEY_FORM = "Enter the API key as Semaphore shows it: letters and digits";
const SENDER_FORM = "Enter a sender name registered with Semaphore: up to 11 letters and digits";
const RELOAD = "Text messages are not available yet. Reload and try again.";
const TRY_AGAIN = "Could not save, try again";

const connection = (more: Partial<SmsView> = {}): SmsView => ({ available: true, connected: true, senderName: "ROSAS", connectedAt: "2027-01-01T16:30:00Z", ...more });
const none = connection({ connected: false, senderName: null, connectedAt: null });

describe("apiKeyProblem", () => {
  it("is nothing for 8 to 100 letters and digits", () => {
    for (const key of [KEY, "a".repeat(8), "Z9".repeat(50)]) expect(apiKeyProblem(key)).toBeNull();
  });

  it.each([
    ["nothing", ""],
    ["7 characters", "a".repeat(7)],
    ["101 characters", "a".repeat(101)],
    ["a space inside", `${"a".repeat(8)} ${"a".repeat(8)}`],
    ["a dash", `${"a".repeat(8)}-1`],
    ["a letter with an accent", `${"a".repeat(8)}ñ`],
    ["a line break after it", `${KEY}\n`],
  ])("says how a key looks for %s, and does not repeat it", (_what, typed) => {
    expect(apiKeyProblem(typed)).toBe(KEY_FORM);
  });
});

describe("senderNameProblem", () => {
  it("is nothing for 1 to 11 letters and digits, and for none: the account has one of its own", () => {
    for (const name of ["", "R", "ROSAS", "Rosa2027abc"]) expect(senderNameProblem(name)).toBeNull();
  });

  it.each([
    ["12 characters", "ROSASFOODS12"],
    ["a dot", "rosas.ph"],
    ["a space inside", "ROSA S"],
    ["an accent", "NIÑO"],
  ])("says what one is for %s, and does not repeat it", (_what, typed) => {
    expect(senderNameProblem(typed)).toBe(SENDER_FORM);
  });
});

describe("readSmsForm", () => {
  function form(apiKey: string, senderName: string) {
    const data = new FormData();
    data.set("apiKey", apiKey);
    data.set("senderName", senderName);
    return readSmsForm(data);
  }

  it("drops the spaces at both ends of each", () => {
    expect(form(`  ${KEY}\n`, " ROSAS ")).toEqual({ input: { apiKey: KEY, senderName: "ROSAS" }, errors: {} });
  });

  it("leaves an empty sender name out", () => {
    for (const empty of ["", "   "]) expect(form(KEY, empty).input).toEqual({ apiKey: KEY });
  });

  it("has no input once either is wrong, and a message for each that is", () => {
    expect(form("", "")).toEqual({ input: null, errors: { apiKey: KEY_FORM } });
    expect(form(KEY, "rosas.ph")).toEqual({ input: null, errors: { senderName: SENDER_FORM } });
    expect(form("short", "rosas.ph")).toEqual({ input: null, errors: { apiKey: KEY_FORM, senderName: SENDER_FORM } });
  });
});

describe("how the account stands", () => {
  it("says since which day in Manila, and whose name a text shows", () => {
    expect(smsText(connection())).toBe("Connected since Sat, 2 Jan 2027. Texts show as from ROSAS.");
    expect(smsText(connection({ senderName: null }))).toBe("Connected since Sat, 2 Jan 2027. Texts show as from the account's own sender name.");
  });

  it("says that none go out while none is connected, and to connect one again whose key was lost", () => {
    expect(smsText(none)).toBe("No Semaphore account is connected, so no texts go out. If you connected one before, connect it again.");
  });

  it("says that the server cannot keep a key", () => {
    expect(smsText({ ...none, available: false })).toBe("Text messages are not set up on this server, so no account can be connected.");
  });
});

it("tells who pays, what is texted and when, and what county cannot check", () => {
  expect(SMS_NOTES).toEqual([
    "A reseller with texts on gets a text when you confirm or cancel their order. Nothing else is texted, and a text never has a link.",
    "Texts go from your business's own Semaphore account, and Semaphore charges that account for each one.",
    "Texts go out between 7:00 AM and 9:00 PM. One made later waits until morning. A reseller gets at most 6 a day.",
    "The API key can spend your Semaphore credits. county keeps it sealed and never shows it again.",
    "county cannot check your credits or your sender name. If either is wrong, texts show as failed or not known.",
  ]);
});

describe("reading the account", () => {
  it("is the API's answer", async () => {
    const get = answering(connection());
    expect(await readSms(get)).toEqual(connection());
    expect(get.mock.calls).toEqual([["/settings/sms"]]);
  });

  it.each([undefined, {}, { available: true }, { connected: true }])("refuses a body that was cut off: %j", async (body) => {
    await expect(readSms(answering(body))).rejects.toThrow("The answer does not hold the account");
  });

  it("says Reload on the 404 of an older API, nothing of a 401, and of the rest to try again", () => {
    expect(smsFailure(refused(404))).toBe(RELOAD);
    expect(smsFailure(refused(401))).toBeNull();
    for (const error of [refused(500), new TypeError("Failed to fetch")]) expect(smsFailure(error)).toBe("Could not load text messages, try again");
  });
});

describe("connectSms", () => {
  const input = { apiKey: KEY, senderName: "ROSAS" };
  const of = (answer: unknown) => connectSms({ put: answer instanceof Error ? refusing(answer) : answering(answer) }, input);
  const says = (errors: Record<string, string>) => ({ kind: "refused", errors });

  it("sends what was typed in the body, and gives the account as it is now", async () => {
    const put = answering(connection());
    expect(await connectSms({ put }, input)).toEqual({ kind: "saved", connection: connection() });
    expect(put.mock.calls).toEqual([["/settings/sms", input]]);
  });

  it("says under each field, in the API's words, what is wrong with it", async () => {
    expect(await of(refused(422, { errors: { apiKey: "Semaphore did not accept this key" } }))).toEqual(says({ apiKey: "Semaphore did not accept this key" }));
    expect(await of(refused(422, { errors: { senderName: SENDER_FORM } }))).toEqual(says({ senderName: SENDER_FORM }));
  });

  it.each(["Semaphore could not confirm this key. Nothing was changed. Try again.", "Text messages are not set up on this server"])("says in the API's words why there is no answer: %s", async (detail) => {
    expect(await of(refused(503, { detail }))).toEqual(says({ form: detail }));
  });

  it("says that only the owner may, Reload on a 404, nothing of a 401, and else to try again", async () => {
    expect(await of(refused(403))).toEqual(says({ form: "Only the owner can do this" }));
    expect(await of(refused(404, { detail: "Not found" }))).toEqual(says({ form: RELOAD }));
    expect(await of(refused(401))).toEqual(says({}));
    for (const failure of [refused(503), refused(502, { detail: "Bad gateway" }), refused(422), new TypeError("Failed to fetch"), {}]) expect(await of(failure)).toEqual(says({ form: TRY_AGAIN }));
  });

  it("repeats the key and the name in no message", async () => {
    for (const status of [400, 401, 403, 404, 422, 500, 502, 503]) expect(JSON.stringify(await of(refused(status)))).not.toMatch(new RegExp(`${KEY}|ROSAS`));
  });
});

describe("disconnectSms", () => {
  it("sends nothing but the request, and gives the account as it is now", async () => {
    const remove = answering(none);
    expect(await disconnectSms({ delete: remove })).toEqual({ kind: "saved", connection: none });
    expect(remove.mock.calls).toEqual([["/settings/sms"]]);
  });

  it("says Reload on a 404, and to try again when it is not known what was done", async () => {
    expect(await disconnectSms({ delete: refusing(refused(404)) })).toEqual({ kind: "refused", errors: { form: RELOAD } });
    for (const remove of [refusing(refused(500)), answering({})]) expect(await disconnectSms({ delete: remove })).toEqual({ kind: "refused", errors: { form: TRY_AGAIN } });
  });
});
