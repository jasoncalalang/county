// Paging and search on the real stack (PI4): the real API's pages, cursors and search, read by the
// production web build. The fake API's version of these screens is in e2e/demo.spec.ts; this one
// catches drift between the two, and checks that a second owner never reads the first owner's rows.
import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { API_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, signedIn } from "./support";

const ALICE = "paging-alice";
const BOB = "paging-bob";
const pad = (n: number) => String(n).padStart(2, "0");

test("50 products and Load more, a search of products and of resellers, and a second owner finds nothing of the first's", async ({ browser }) => {
  await createBusinessApi(ALICE, "Alice Foods");
  // Fifty-one products: the page shows the first 50 by id, so the last one made is the 51st.
  for (let i = 1; i <= 50; i += 1) await addProductApi(ALICE, `Item ${pad(i)}`, "pack", 10 + i);
  await addProductApi(ALICE, "Alice Tocino", "kg", 320);
  await addResellerApi(ALICE, "Alice Rosa", "0917 000 1111");
  await addResellerApi(ALICE, "Alice Mila", "0917 000 2222");

  const alice = await signedIn(browser, ALICE);
  await alice.goto("/products");
  const table = alice.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 products
  await expect(table.getByRole("cell", { name: "Alice Tocino" })).toHaveCount(0);
  await alice.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("cell", { name: "Alice Tocino" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(alice.getByRole("button", { name: "Load more" })).toHaveCount(0);

  await alice.getByRole("search").getByLabel("Search products").fill("TOCINO");
  await alice.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("cell", { name: "Alice Tocino" })).toBeVisible();
  await expect(alice).toHaveURL(/\/products$/);

  await alice.goto("/resellers");
  const resellers = alice.getByRole("table");
  await expect(resellers.getByRole("row")).toHaveCount(3);
  await alice.getByRole("search").getByLabel("Search resellers").fill("ros");
  await alice.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(resellers.getByRole("row")).toHaveCount(2);
  await expect(resellers.getByRole("cell", { name: "Alice Rosa" })).toBeVisible();
  await expect(resellers.getByRole("cell", { name: "Alice Mila" })).toHaveCount(0);
  // A mobile number is not searched.
  await alice.getByRole("search").getByLabel("Search resellers").fill("1111");
  await alice.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(alice.getByText("No resellers match “1111”.")).toBeVisible();

  // A second owner: their own search finds nothing of Alice's, in the screens and by the API.
  await createBusinessApi(BOB, "Bob Foods");
  await addProductApi(BOB, "Bob Ham", "pack", 100);
  await addResellerApi(BOB, "Bob Mila", "0917 000 3333");
  const bob = await signedIn(browser, BOB);
  await bob.goto("/products");
  await bob.getByRole("search").getByLabel("Search products").fill("tocino");
  await bob.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(bob.getByText("No products match “tocino”.")).toBeVisible();
  await bob.goto("/resellers");
  await bob.getByRole("search").getByLabel("Search resellers").fill("rosa");
  await bob.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(bob.getByText("No resellers match “rosa”.")).toBeVisible();

  // Alice's next-page cursor, handed to Bob, only moves Bob within Bob's rows.
  const first = await ownerApi(ALICE, "/products?limit=1");
  expect(first.body.items).toHaveLength(1);
  expect(first.body.nextCursor).toEqual(expect.any(String));
  const bobs = await ownerApi(BOB, `/products?after=${encodeURIComponent(first.body.nextCursor)}`);
  expect(bobs.status).toBe(200);
  // Bob's product was made after Alice's, so it is after her first row; nothing of Alice's follows it.
  expect(bobs.body.items.map((row: { name: string }) => row.name)).toEqual(["Bob Ham"]);
  expect((await ownerApi(BOB, "/products?q=tocino")).body).toEqual({ items: [], nextCursor: null });
  expect((await ownerApi(BOB, "/resellers?q=rosa")).body).toEqual({ items: [], nextCursor: null });
  expect((await ownerApi(BOB, "/products?limit=0")).status).toBe(422);
});

const CARLA = "paging-carla";

/** Straight to the API under a reseller's link, as the order page does. */
async function orderThroughLink(link: string, sellingUnitId: number) {
  const token = link.split("/order/")[1];
  const placed = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity: 1 }], note: "", idempotencyKey: randomUUID() }),
  });
  expect(placed.status).toBe(201);
}

test("51 orders for one date: the chips say 51 over 50 rows, a search finds by reseller and by number, and so does a quote search", async ({ browser }) => {
  await createBusinessApi(CARLA, "Carla Foods");
  // Orders are placed in real time and belong to a delivery date that changes at the cut-off, so the cut-off is put 12 hours away.
  const manila = new Date(Date.now() + (8 + 12) * 3_600_000);
  const cutoff = `${String(manila.getUTCHours()).padStart(2, "0")}:${String(manila.getUTCMinutes()).padStart(2, "0")}`;
  const settings = (await ownerApi(CARLA, "/settings")).body as { name: string; deliveryDays: number[] };
  expect((await ownerApi(CARLA, "/settings", { method: "PUT", body: { name: settings.name, cutoff, deliveryDays: settings.deliveryDays } })).status).toBe(200);
  const sellingUnitId = await baseSellingUnitApi(CARLA, await addProductApi(CARLA, "Longganisa Hamonado", "pack", 120));
  const rosa = await addResellerApi(CARLA, "Carla Rosa", "0917 000 4444");
  const tomas = await addResellerApi(CARLA, "Carla Tomas", "0917 000 5555");
  for (let i = 0; i < 50; i += 1) await orderThroughLink(rosa.orderLink, sellingUnitId);
  await orderThroughLink(tomas.orderLink, sellingUnitId);
  // Quotes #Q1 and #Q3 for Rosa, #Q2 for Tomas.
  const expiresOn = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Manila" }).format(new Date(Date.now() + 7 * 86_400_000));
  for (const reseller of [rosa, tomas, rosa]) {
    const made = await ownerApi(CARLA, "/quotes", { method: "POST", body: { resellerId: reseller.id, lines: [{ sellingUnitId, quantity: 1 }], expiresOn } });
    expect(made.status).toBe(201);
  }

  const page = await signedIn(browser, CARLA);
  await page.goto("/orders");
  const table = page.getByRole("table");
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Placed 51" })).toBeVisible();
  await expect(page.getByText("51 orders · ₱6,120.00")).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 orders, newest first: #51 down to #2
  await expect(table.getByRole("link", { name: "#51", exact: true })).toBeVisible();
  await expect(table.getByRole("link", { name: "#1", exact: true })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "Orders, 51 to confirm" })).toBeVisible();

  const search = page.getByRole("search");
  await search.getByLabel("Search orders").fill("TOMAS");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("link", { name: "#51", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible(); // a search does not change the chips
  await search.getByLabel("Search orders").fill("#7");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("link", { name: "#7", exact: true })).toBeVisible();
  await search.getByLabel("Search orders").fill("zzz");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(page.getByText("No orders match “zzz”.")).toBeVisible();
  await search.getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(51);
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);

  await page.goto("/quotes");
  await expect(page.getByRole("button", { name: "All 3" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Draft 3" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(4);
  await search.getByLabel("Search quotes").fill("tomas");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("link", { name: "#Q2", exact: true })).toBeVisible();
  await search.getByLabel("Search quotes").fill("#Q3");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("link", { name: "#Q3", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "All 3" })).toBeVisible();
});
