"use client";
import { useState } from "react";

/** What a dialog was asked for, or null while it is closed; `onDone` reads again what is behind it. */
export function useAsked<T>(onDone: () => void) {
  // Each opening is an object of its own: the same may be asked for twice.
  const [opening, setOpening] = useState<{ asked: T } | null>(null);
  const ask = (asked: T) => setOpening({ asked });
  // A save may be answered after its dialog was closed and another opened: that one stays.
  const close = () => setOpening((now) => (now === opening ? null : now));
  const done = () => {
    close();
    onDone();
  };
  return { asked: opening && opening.asked, ask, close, done };
}
