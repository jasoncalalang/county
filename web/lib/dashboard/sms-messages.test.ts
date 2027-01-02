import { describe, expect, it } from "vitest";
import type { SmsMessageView } from "../api-types";
import { smsKindText, smsOutcome } from "./sms-messages";

// The list of texts (plan PI19, E-W3). "Sent" is no promise that it arrived, and "Not known" is no failure (T37): the
// words are exact. What is said when the list does not load is smsFailure's, tested in sms.test.ts.

type State = SmsMessageView["state"];
type Reason = SmsMessageView["reason"];

describe("smsKindText", () => {
  it("says what the reseller was told", () => {
    expect([smsKindText("confirmed"), smsKindText("cancelled")]).toEqual(["Order confirmed", "Order cancelled"]);
  });

  it("has words for a kind of a newer API", () => {
    expect([smsKindText("delivered" as "confirmed"), smsKindText("constructor" as "confirmed")]).toEqual(["About the order", "About the order"]);
  });
});

describe("smsOutcome", () => {
  it.each<[State, string, string | null]>([
    ["waiting", "Waiting", "It goes out within a few minutes, or at 7:00 AM if it is night."],
    ["sent", "Sent", null],
    ["failed", "Failed", "Semaphore did not send it. county does not try again."],
    ["unknown", "Not known", "Semaphore gave no clear answer. The reseller may or may not have this text. county does not send it again."],
  ])("says of %s: %s", (state, word, sentence) => {
    expect(smsOutcome({ state, reason: null })).toEqual({ word, sentence });
  });

  it.each<[Reason, string]>([
    ["switched_off", "Texts were turned off for this reseller before it went out."],
    ["blocked", "The reseller was blocked before it went out."],
    ["not_connected", "No Semaphore account was connected when it was due."],
    ["overtaken", "The order changed again before it went out."],
    ["expired", "It waited more than 18 hours, which is too late to be of use."],
    ["limit", "The reseller already had 6 texts that day."],
    ["no_number", "The reseller's mobile number is not one a text can go to."],
    ["refused_text", "county held it back. The text was too long or could be taken for a link, which can come from the business name."],
  ])("says why it was not sent: %s", (reason, sentence) => {
    expect(smsOutcome({ state: "not_sent", reason })).toEqual({ word: "Not sent", sentence });
  });

  it("makes up no reason for one it does not know, or for none", () => {
    for (const reason of ["holiday", "toString", null]) {
      expect(smsOutcome({ state: "not_sent", reason: reason as Reason })).toEqual({ word: "Not sent", sentence: null });
    }
  });

  it("takes a state of a newer API for none of these", () => {
    for (const state of ["delivered", "constructor"]) {
      expect(smsOutcome({ state: state as State, reason: null })).toEqual({ word: "Not shown here", sentence: "Reload to see what became of it." });
    }
  });
});
