"use client";
import { useState } from "react";
import { searchText } from "@/lib/dashboard/paging";
import ui from "../../ui.module.css";

/**
 * The search above a list. It searches on Enter or the button, not on every key, and keeps the
 * text here: the text is not in the page address, so a name never reaches browser history.
 */
export function SearchBox({ label, hint, onSearch }: { label: string; hint?: string; onSearch: (text: string | null) => void }) {
  const [text, setText] = useState("");
  return (
    <form
      role="search"
      className={ui.search}
      onSubmit={(event) => {
        event.preventDefault();
        onSearch(searchText(text));
      }}
    >
      <input type="search" aria-label={label} placeholder={hint} value={text} maxLength={80} autoComplete="off" onChange={(e) => setText(e.target.value)} />
      <button type="submit" className={ui.secondary}>
        Search
      </button>
      <button
        type="button"
        className={ui.secondary}
        onClick={() => {
          setText("");
          onSearch(null);
        }}
      >
        Clear
      </button>
    </form>
  );
}
