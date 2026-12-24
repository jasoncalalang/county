// The save step of a download (plan SF1): an object URL for the blob, a click on a download link,
// and a timer that revokes the URL. The browser's part is passed in, so this is tested without one.

/**
 * How long after the click the URL is revoked, in milliseconds. A browser may still be reading it
 * when the click returns, Safari above all: revoked too soon, nothing is saved. FileSaver.js waits
 * the same 40 seconds.
 */
export const REVOKE_AFTER_MS = 40_000;

export interface SaveTools {
  createUrl(blob: Blob): string;
  revokeUrl(url: string): void;
  /** Clicks a temporary link that saves the URL under this name. */
  click(url: string, filename: string): void;
  later(run: () => void, ms: number): void;
}

export function saveFile(tools: SaveTools, blob: Blob, filename: string): void {
  const url = tools.createUrl(blob);
  tools.click(url, filename);
  tools.later(() => tools.revokeUrl(url), REVOKE_AFTER_MS);
}
