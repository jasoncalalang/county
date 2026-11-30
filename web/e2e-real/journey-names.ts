/** The file name of the screenshot a journey step writes, such as `03-add-three-products.png`. */
export function shotFile(index: number, title: string): string {
  throw new Error("not implemented");
}

/** Matches the text of an order link or a quote link: a credential that must not appear in a picture. */
export const ORDER_LINK: RegExp = /(?!)/;
