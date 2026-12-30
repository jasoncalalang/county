import { expect, type APIRequestContext, type Page } from "@playwright/test";

/** The page names county's three icons, and a caller with no credential gets each of them, and /favicon.ico, with no redirect. */
export async function expectCountyIcons(page: Page, anonymous: APIRequestContext) {
  const addresses = ["/favicon.ico"];
  for (const link of ['link[rel="icon"][type="image/svg+xml"]', 'link[rel="icon"][href^="/favicon.ico"]', 'link[rel="apple-touch-icon"]']) {
    await expect(page.locator(link)).toHaveCount(1);
    addresses.push((await page.locator(link).getAttribute("href"))!);
  }
  for (const address of addresses) {
    const icon = await anonymous.get(address, { maxRedirects: 0 });
    expect(icon.status(), address).toBe(200);
    expect(icon.headers()["content-type"], address).toMatch(/^image\//);
  }
}
