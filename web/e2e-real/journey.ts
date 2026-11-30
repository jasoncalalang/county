// The glue for the journey specs: named steps that each leave a picture of the screen they end
// on. Pictures go to web/journey-screens/<journey>/NN-<step>.png and into the Playwright report.
import { mkdirSync, readdirSync, rmSync } from "node:fs";
import path from "node:path";
import { expect, test, type Locator, type Page } from "@playwright/test";
import { ORDER_LINK, journeyFolder, shotFile } from "./journey-names";

const ROOT = path.join(__dirname, "..", "journey-screens");

/** Every order link or quote link on the page. Pictures get forwarded, and a link is a credential. */
export function orderLinkText(page: Page): Locator {
  return page.getByText(ORDER_LINK);
}

export function createJourney(name: string) {
  const dir = path.join(ROOT, journeyFolder(name));
  const written: string[] = [];

  return {
    /** Runs `body` as a named step, then takes a full-page picture of `page` with order links masked. */
    async step(title: string, page: Page, body: () => Promise<void>): Promise<void> {
      await test.step(title, async () => {
        await body();
        if (written.length === 0) {
          rmSync(dir, { recursive: true, force: true });
          mkdirSync(dir, { recursive: true });
        }
        const file = shotFile(written.length + 1, title);
        const target = path.join(dir, file);
        await page.screenshot({
          path: target,
          fullPage: true,
          animations: "disabled",
          caret: "hide",
          mask: [orderLinkText(page)],
        });
        written.push(file);
        await test.info().attach(title, { path: target, contentType: "image/png" });
      });
    },

    /** The folder holds exactly the pictures this run took, numbered from 01 without a gap. */
    expectScreens(): void {
      const files = readdirSync(dir).sort();
      expect(files.length).toBeGreaterThan(0);
      expect(files).toEqual(written);
      files.forEach((file, i) => expect(file.slice(0, 2)).toBe(String(i + 1).padStart(2, "0")));
    },
  };
}
