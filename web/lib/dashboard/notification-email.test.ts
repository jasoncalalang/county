import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import { emailFailure, emailSwitch, readEmailSetting, saveEmail } from "./notification-email";

const answering = (body: unknown) => vi.fn().mockResolvedValue(body);
const refusing = (error: unknown) => vi.fn().mockRejectedValue(error);

const LIMIT = "At most 100 emails a day go out for the whole business. Everything always shows in this list.";

describe("emailSwitch", () => {
  const ADDRESS = "Emails go to luz@example.com, the Google account you sign in with.";

  it.each([false, true])("shows what the API said (%s), to whom it goes and the limit", (email) => {
    expect(emailSwitch({ email, emailAvailable: true }, "luz@example.com")).toEqual({ checked: email, disabled: false, notes: [ADDRESS, LIMIT] });
  });

  it("says that no email can come to a member with no address", () => {
    const none = "county has no email address for you, so no email can reach you. It takes the address from Google when you sign in.";
    expect(emailSwitch({ email: false, emailAvailable: true }, null).notes).toEqual([none, LIMIT]);
  });

  it("cannot be turned on while the server sends none, and says why in the place of the rest", () => {
    const off = { checked: false, disabled: true, notes: ["Email is not set up on this server, so it cannot be turned on."] };
    expect(emailSwitch({ email: false, emailAvailable: false }, "luz@example.com")).toEqual(off);
    expect(emailSwitch({ email: false, emailAvailable: false }, null)).toEqual(off);
  });

  it("can still be turned off then, by who has it on", () => {
    expect(emailSwitch({ email: true, emailAvailable: false }, "luz@example.com")).toEqual({
      checked: true,
      disabled: false,
      notes: ["Email is not set up on this server, so nothing is sent."],
    });
  });
});

describe("readEmailSetting", () => {
  it("is the API's answer", async () => {
    const get = answering({ email: true, emailAvailable: true });
    expect(await readEmailSetting(get)).toEqual({ email: true, emailAvailable: true });
    expect(get.mock.calls).toEqual([["/notifications/settings"]]);
  });

  it.each([undefined, {}, { email: true }, { emailAvailable: true }, { email: "true", emailAvailable: true }])("refuses a body that was cut off: %j", async (body) => {
    await expect(readEmailSetting(answering(body))).rejects.toThrow("The email setting was cut off");
  });

  it("throws what the API refused with", async () => {
    await expect(readEmailSetting(refusing(new ApiError({ status: 404 })))).rejects.toBeInstanceOf(ApiError);
  });
});

describe("saveEmail", () => {
  it("sends the choice and nothing else, and gives the answer", async () => {
    const put = answering({ email: true, emailAvailable: true });
    expect(await saveEmail({ put }, true)).toEqual({ kind: "saved", setting: { email: true, emailAvailable: true } });
    expect(put.mock.calls).toEqual([["/notifications/settings", { email: true }]]);
  });

  it("says in the API's words that the server sends none, and that the setting is to be read again", async () => {
    const error = new ApiError({ status: 503, detail: "Email is not set up on this server" });
    expect(await saveEmail({ put: refusing(error) }, true)).toEqual({ kind: "refused", message: "Email is not set up on this server", readAgain: true });
  });

  it("says to try again when what answered 503 has no words, as a gateway has not", async () => {
    expect(await saveEmail({ put: refusing(new ApiError({ status: 503 })) }, true)).toEqual({ kind: "refused", message: "Could not save, try again", readAgain: true });
  });

  it("says of any other failure to try again, and nothing of a 401", async () => {
    for (const put of [refusing(new ApiError({ status: 404, detail: "Not found" })), refusing(new ApiError({ status: 500 })), refusing(new TypeError("network")), answering({})]) {
      expect(await saveEmail({ put }, false)).toEqual({ kind: "refused", message: "Could not save, try again", readAgain: false });
    }
    expect(await saveEmail({ put: refusing(new ApiError({ status: 401, detail: "Please sign in again" })) }, true)).toEqual({ kind: "refused", message: null, readAgain: false });
  });
});

describe("emailFailure", () => {
  it("says for an API of before it that there is none yet, of a 401 nothing, and of the rest to try again", () => {
    expect(emailFailure(new ApiError({ status: 404 }))).toBe("Email is not available yet. Reload and try again.");
    expect(emailFailure(new ApiError({ status: 401 }))).toBeNull();
    for (const error of [new ApiError({ status: 500 }), new TypeError("network"), new Error("The email setting was cut off")]) {
      expect(emailFailure(error)).toBe("Could not load your email setting, try again");
    }
  });
});
