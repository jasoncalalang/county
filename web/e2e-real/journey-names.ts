const MAX_SLUG = 60;

/** The file name of the screenshot a journey step writes, such as `03-add-three-products.png`. */
export function shotFile(index: number, title: string): string {
  if (!Number.isInteger(index) || index < 1) throw new Error(`The screenshot index must be at least 1, got ${index}.`);
  const slug = title
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, MAX_SLUG);
  if (slug === "") throw new Error("The step title has no letters or digits to name a file with.");
  return `${String(index).padStart(2, "0")}-${slug}.png`;
}

/** Matches the text of an order link or a quote link: a credential that must not appear in a picture. */
export const ORDER_LINK: RegExp = /\/order\/[A-Za-z0-9_-]{22}/;

/** The folder a journey's pictures go in, checked because the folder is emptied with a recursive delete. */
export function journeyFolder(name: string): string {
  if (!/^[a-z0-9]+(-[a-z0-9]+)*$/.test(name)) {
    throw new Error(`The journey name must be lowercase letters, digits and inner hyphens, got "${name}".`);
  }
  return name;
}
