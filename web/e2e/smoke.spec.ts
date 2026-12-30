import { expect, test } from "@playwright/test";
import { expectCountyIcons } from "./icons";

test("home page renders", async ({ page }) => {
  await page.goto("/");

  await expect(page.getByRole("heading", { level: 1, name: "county" })).toBeVisible();
});

for (const width of [390, 1280]) {
  test(`the sign-in card shows the logo at ${width} px, and is still called county`, async ({ page }) => {
    await page.setViewportSize({ width, height: 800 });
    await page.goto("/");

    const logo = page.getByRole("heading", { level: 1, name: "county" }).getByRole("img");
    await expect(logo).toBeVisible();
    await expect.poll(() => logo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
    const card = (await page.locator("form").boundingBox())!;
    const box = (await logo.boundingBox())!;
    expect(box.x).toBeGreaterThanOrEqual(card.x);
    expect(box.y).toBeGreaterThanOrEqual(card.y);
    expect(box.x + box.width).toBeLessThanOrEqual(card.x + card.width);
    expect(box.y + box.height).toBeLessThanOrEqual(card.y + card.height);
    await expect(page).toHaveTitle("county");
  });
}

test("signed out, the sign-in page has county's icons", async ({ page, request }) => {
  await page.goto("/");

  await expectCountyIcons(page, request);
});

// An SVG it answered would be a document of our origin: it stays closed to them (images.dangerouslyAllowSVG is not set).
test("the image optimiser answers no SVG", async ({ request }) => {
  const response = await request.get("/_next/image?url=%2Ficon.svg&w=32&q=75");

  expect(response.status()).toBeGreaterThanOrEqual(400);
  expect(response.headers()["content-type"] ?? "").not.toMatch(/^image\//);
});

test("healthz answers ok", async ({ request }) => {
  const response = await request.get("/healthz");

  expect(response.status()).toBe(200);
  expect(await response.text()).toBe("ok");
});
