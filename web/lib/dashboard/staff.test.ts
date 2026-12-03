import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import { invitationState, inviteFailure, inviteHint, memberName, readInviteForm, removeWarning } from "./staff";

// The Staff screen's logic (ADR 0022): what the invite form accepts, how an invitation reads at a
// given time, the line the owner copies to the invited person, and what a refusal says.

const MESSAGE = "Enter an email address such as maria@gmail.com";

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

const refused = { ok: false, errors: { email: MESSAGE } };

describe("readInviteForm", () => {
  it("builds a request from the trimmed address and leaves its case to the API", () => {
    expect(readInviteForm(form({ email: "  Maria.Cruz+shop@Gmail.com " }))).toEqual({
      ok: true,
      input: { email: "Maria.Cruz+shop@Gmail.com" },
    });
  });

  it("accepts the longest address the API stores: 64 before the @ and 254 in all", () => {
    const address = `${"a".repeat(64)}@${"b".repeat(63)}.${"b".repeat(63)}.${"b".repeat(61)}`;
    expect(address.length).toBe(254);
    expect(readInviteForm(form({ email: address }))).toEqual({ ok: true, input: { email: address } });
  });

  it("refuses an address that is missing, empty or blank", () => {
    expect(readInviteForm(form({}))).toEqual(refused);
    expect(readInviteForm(form({ email: "" }))).toEqual(refused);
    expect(readInviteForm(form({ email: "   " }))).toEqual(refused);
  });

  it("refuses 255 characters and 65 before the @", () => {
    const long = `${"a".repeat(64)}@${"b".repeat(63)}.${"b".repeat(63)}.${"b".repeat(62)}`;
    expect(long.length).toBe(255);
    expect(readInviteForm(form({ email: long }))).toEqual(refused);
    expect(readInviteForm(form({ email: `${"a".repeat(65)}@gmail.com` }))).toEqual(refused);
  });

  it.each([
    ["no @", "maria.gmail.com"],
    ["two @", "maria@@gmail.com"],
    ["a second @ after the domain", "maria@gmail.com@evil.test"],
    ["nothing before the @", "@gmail.com"],
    ["no dot in the domain", "maria@gmail"],
    ["a trailing dot", "maria@gmail."],
    ["a space inside", "maria cruz@gmail.com"],
    ["a NUL", "maria\u0000@gmail.com"],
    ["a line break", "maria@gmail.com\nbcc@evil.test"],
    ["a quote", 'maria"@gmail.com'],
    ["a less-than sign", "<script>@gmail.com"],
    ["a Cyrillic look-alike letter", "mаria@gmail.com"],
    ["a non-ASCII domain", "maria@gmаil.com"],
  ])("refuses %s", (_name, email) => {
    expect(readInviteForm(form({ email }))).toEqual(refused);
  });

  it("never repeats what was typed in the message", () => {
    const result = readInviteForm(form({ email: "typed@nowhere" }));
    expect(JSON.stringify(result)).not.toContain("typed");
  });
});

describe("invitationState", () => {
  const invitation = { expiresAt: "2026-12-10T05:00:00Z" };
  const at = new Date("2026-12-10T05:00:00Z");

  it("is pending before the expiry", () => {
    expect(invitationState(invitation, new Date(at.getTime() - 1))).toBe("pending");
    expect(invitationState(invitation, new Date("2026-12-03T05:00:00Z"))).toBe("pending");
  });

  it("is expired at the instant, as the API counts it, and after", () => {
    expect(invitationState(invitation, at)).toBe("expired");
    expect(invitationState(invitation, new Date(at.getTime() + 1))).toBe("expired");
  });
});

describe("inviteHint", () => {
  it("is the sentence to send: where to go, which Google account, and how long it lasts", () => {
    expect(inviteHint("https://county.example", "maria@gmail.com")).toBe(
      "Ask them to open https://county.example and sign in with Google as maria@gmail.com. The invitation lasts 7 days.",
    );
  });
});

describe("removeWarning", () => {
  it("says access ends now, that links they saw work until the owner reissues them, and to cancel any invitation still open", () => {
    expect(removeWarning).toBe("Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them.");
  });
});

describe("inviteFailure", () => {
  it("shows the API's message under the address when it named the field", () => {
    const error = new ApiError({ status: 422, errors: { email: MESSAGE } });
    expect(inviteFailure(error)).toEqual({ email: MESSAGE });
  });

  it("shows the limit the API reached as the form's message", () => {
    const error = new ApiError({ status: 409, detail: "A business can have at most 50 staff and open invitations" });
    expect(inviteFailure(error)).toEqual({ form: "A business can have at most 50 staff and open invitations" });
  });

  it("says only the owner may for a 403, and to try again for anything else", () => {
    expect(inviteFailure(new ApiError({ status: 403 }))).toEqual({ form: "Only the owner can do this" });
    expect(inviteFailure(new ApiError({ status: 500 }))).toEqual({ form: "Could not save, try again" });
    expect(inviteFailure(new TypeError("network"))).toEqual({ form: "Could not save, try again" });
  });
});

describe("memberName", () => {
  it("is the display name", () => {
    expect(memberName({ displayName: "Ramon Cruz", email: "ramon.cruz@gmail.com" })).toBe("Ramon Cruz");
  });

  it("is the address when there is no display name, or it is blank", () => {
    expect(memberName({ displayName: null, email: "ramon.cruz@gmail.com" })).toBe("ramon.cruz@gmail.com");
    expect(memberName({ displayName: "  ", email: "ramon.cruz@gmail.com" })).toBe("ramon.cruz@gmail.com");
  });

  it("is a plain word when there is neither", () => {
    expect(memberName({ displayName: null, email: null })).toBe("Staff member");
    expect(memberName({ displayName: "", email: " " })).toBe("Staff member");
  });
});
