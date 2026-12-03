// Paging and search on the real stack (PI4): the real API's pages, cursors and search, read by the
// production web build. The fake API's version of these screens is in e2e/demo.spec.ts; this one
// catches drift between the two, and checks that a second owner never reads the first owner's rows.
import { expect, test } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, signedIn } from "./support";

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
