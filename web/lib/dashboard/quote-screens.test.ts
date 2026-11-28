import { describe, expect, it } from "vitest";
import { quoteActionMessage, quoteConflictMessage } from "./quotes";

// The words the quote detail page shows after the owner sends or cancels a quote.

describe("quoteActionMessage", () => {
  it("says which quote was sent", () => {
    expect(quoteActionMessage("send", 12)).toBe("Quote #Q12 sent");
  });

  it("says which quote was cancelled", () => {
    expect(quoteActionMessage("cancel", 3)).toBe("Quote #Q3 cancelled");
  });
});

describe("quoteConflictMessage", () => {
  it("gives the API's own refusal when the quote is in the status the owner saw", () => {
    expect(quoteConflictMessage("Quote cannot be sent", "draft", "draft")).toBe("Quote cannot be sent");
  });

  it("says what the quote is now when it has moved on", () => {
    expect(quoteConflictMessage("Quote cannot be sent", "draft", "cancelled")).toBe("This quote is now cancelled");
    expect(quoteConflictMessage("Quote cannot be cancelled", "sent", "accepted")).toBe("This quote is now accepted");
  });
});
