"use client";
import { useState } from "react";

/** What a dialog was asked for, or null while it is closed; `onDone` reads again what is behind it. */
export function useAsked<T>(onDone: () => void) {
  const [asked, setAsked] = useState<T | null>(null);
  // A save may be answered after its dialog was closed and another opened: that one stays.
  const close = () => setAsked((now) => (now === asked ? null : now));
  const done = () => {
    close();
    onDone();
  };
  return { asked, ask: setAsked, close, done };
}
