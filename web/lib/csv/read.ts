// Reads a CSV file's text (plan PI8): RFC 4180, bounded. The browser has no reader of its own.

/** One record of the file: the line it starts on, counting from 1, and its cells as written. */
export interface CsvRecord {
  line: number;
  cells: string[];
}

export type CsvRead = { records: CsvRecord[] } | { error: string };

/** The header line and the 500 rows an import takes. */
const MAX_RECORDS = 501;
const MAX_COLUMNS = 20;
const MAX_CELL = 1000;

export function readCsv(source: string): CsvRead {
  const text = source.startsWith("\uFEFF") ? source.slice(1) : source;
  const records: CsvRecord[] = [];
  let at = 0;
  let line = 1;
  while (at < text.length) {
    const start = { at, line };
    const refused = (what: string) => ({ error: `Line ${start.line} has ${what}` });
    const cells: string[] = [];
    for (;;) {
      const cell = text[at] === '"' ? quotedCell(text, at) : plainCell(text, at);
      if ("error" in cell) return refused(cell.error);
      if (cell.value.includes("\0")) return refused("a character that cannot be stored");
      if (cell.value.length > MAX_CELL) return refused(`a cell of more than ${MAX_CELL} characters`);
      cells.push(cell.value);
      if (cells.length > MAX_COLUMNS) return refused(`more than ${MAX_COLUMNS} columns`);
      line += cell.value.match(/\r\n|\r|\n/g)?.length ?? 0;
      at = cell.end;
      if (text[at] !== ",") break;
      at += 1;
    }
    const blank = at === start.at;
    at += text.startsWith("\r\n", at) ? 2 : 1;
    line += 1;
    if (blank) continue;
    if (records.length === MAX_RECORDS) return { error: `Use at most ${MAX_RECORDS - 1} rows in a file` };
    records.push({ line: start.line, cells });
  }
  return { records };
}

/** A cell's value and where the text after it starts: a comma, a line break or the end. */
type Cell = { value: string; end: number } | { error: string };

function plainCell(text: string, at: number): Cell {
  let end = at;
  while (end < text.length && !",\r\n".includes(text[end])) end += 1;
  return { value: text.slice(at, end), end };
}

function quotedCell(text: string, at: number): Cell {
  let close = text.indexOf('"', at + 1);
  // A doubled quote is one quote of the cell, not its end.
  while (close >= 0 && text[close + 1] === '"') close = text.indexOf('"', close + 2);
  if (close < 0) return { error: "a quote that is never closed" };
  const end = close + 1;
  if (end < text.length && !",\r\n".includes(text[end])) return { error: "text after a closing quote" };
  return { value: text.slice(at + 1, close).replaceAll('""', '"'), end };
}
