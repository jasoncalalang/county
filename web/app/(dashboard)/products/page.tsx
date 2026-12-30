"use client";
// 6.7 Products: the price list resellers see (functional spec 3.2).
import Link from "next/link";
import { useCallback, useState } from "react";
import type { ProductEditInput, ProductView, SellingUnitView, UnitView, VariantView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { basePriceEdit, firstPrice, productBody, saveProductFailure } from "@/lib/dashboard/product-form";
import { isOwner } from "@/lib/dashboard/roles";
import { sellingUnitFailure, withSellingUnit } from "@/lib/dashboard/selling-units";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { withVariant } from "@/lib/dashboard/variant-form";
import { AddProduct } from "../_components/add-product";
import { LoadMore } from "../_components/load-more";
import { useLotTracking } from "../_components/lot-tracking-dialog";
import { ProductCard, ProductRow, type Editing } from "../_components/product-row";
import { VariantsDialog } from "../_components/product-variants";
import { PutOnSaleDialog, type FirstPrice } from "../_components/put-on-sale-dialog";
import { SellingUnitsDialog } from "../_components/selling-units-dialog";
import { SearchBox } from "../_components/search-box";
import { Placeholder, useShell } from "../_components/shell";
import { StockTrackingDialog } from "../_components/stock-tracking-dialog";
import { useAsked } from "../_components/use-asked";
import ui from "../../ui.module.css";

export default function ProductsPage() {
  const api = useApi();
  const { toast, role } = useShell();
  const owner = isOwner(role);
  const [editing, setEditing] = useState<Editing>(null);
  const [adding, setAdding] = useState(false);
  const [selling, setSelling] = useState<{ productId: number; variantId?: number } | null>(null);
  const [variantsOf, setVariantsOf] = useState<number | null>(null);

  const {
    rows: products,
    more,
    searchable,
    q,
    search,
    loading,
    edit: editProducts,
    reload,
    loadMore,
  } = useRows<ProductView>(api.get, "/products", {}, {
    enabled: api.ready,
    onError: () => toast("Could not load products, try again", "error"),
  });
  const tracking = useAsked<ProductView>(reload);
  const lots = useLotTracking(reload);
  const onSale = useAsked<FirstPrice>(reload);
  // The API answers staff 403, and they change no unit.
  const fetchUnits = useCallback(() => api.get<UnitView[]>("/units"), [api]);
  const { data: units } = useLoad(fetchUnits, {
    enabled: api.ready && owner,
    onError: () => toast("Could not load units, try again", "error"),
  });

  async function save(product: ProductView, change: Partial<ProductEditInput>): Promise<boolean> {
    try {
      const updated = await api.put<ProductView>(`/products/${product.id}`, productBody(product, change));
      editProducts((all) => all.map((p) => (p.id === updated.id ? updated : p)));
      // Reload, so the order is the API's: a product switched off moves below the active ones.
      reload();
      return true;
    } catch (error) {
      const message = saveProductFailure(error, change);
      if (message) toast(message, "error");
      return false;
    }
  }

  /** Puts one selling unit that was added or saved in the product's row. */
  function showSold(productId: number, saved: SellingUnitView) {
    editProducts((all) => all.map((p) => (p.id === productId ? withSellingUnit(p, saved) : p)));
    // Reload: the dialog may have been closed since, and a later save answered before this one.
    reload();
  }

  function showVariant(productId: number, saved: VariantView) {
    editProducts((all) => all.map((p) => (p.id === productId ? withVariant(p, saved) : p)));
    reload();
  }

  async function savePrice(product: ProductView, text: string): Promise<boolean> {
    const first = firstPrice(product, text);
    if (first) {
      onSale.ask({ product, ...first });
      return true;
    }
    const edit = basePriceEdit(product, text);
    if (!edit) return false;
    try {
      showSold(product.id, await api.put<SellingUnitView>(edit.path, edit.body));
      return true;
    } catch (error) {
      const { price, form } = sellingUnitFailure(error);
      const message = price ?? form;
      if (message) toast(message, "error");
      return false;
    }
  }

  const openSellingUnits = (p: ProductView, variantId: number | undefined) => setSelling({ productId: p.id, variantId });
  const shared = {
    units,
    owner,
    editing,
    onEdit: setEditing,
    onSave: save,
    onPrice: savePrice,
    onSellingUnits: openSellingUnits,
    onVariants: (p: ProductView) => setVariantsOf(p.id),
    onTracking: tracking.ask,
    onLots: lots.ask,
  };
  const productBy = (id: number | undefined | null) => products?.find((p) => p.id === id) ?? null;

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Products</h1>
        <div className={ui.actions}>
          {owner && (
            <>
              <Link href="/import" className={ui.secondary}>
                Import
              </Link>
              <Link href="/products/units" className={ui.secondary}>
                Units
              </Link>
              <Link href="/price-tiers" className={ui.secondary}>
                Price tiers
              </Link>
              <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
                Add product
              </button>
            </>
          )}
        </div>
      </div>

      {searchable && (
        <SearchBox label="Search products" onSearch={search} />
      )}

      {products === null ? (
        <Placeholder />
      ) : products.length === 0 && q !== null ? (
        <div className={ui.empty}>
          <p>No products match “{q}”.</p>
        </div>
      ) : products.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No products yet</h2>
          <p>{owner ? "Add what you sell and its price." : "The owner adds what is sold and its price."}</p>
          {owner && (
            <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
              Add product
            </button>
          )}
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col">Unit</th>
                  <th scope="col" className={ui.right}>
                    Price
                  </th>
                  <th scope="col">Minimum per delivery date</th>
                  <th scope="col">Active</th>
                </tr>
              </thead>
              <tbody>
                {products.map((p) => (
                  <ProductRow key={p.id} product={p} {...shared} />
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {products.map((p) => (
              <ProductCard key={p.id} product={p} {...shared} />
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}

      <VariantsDialog
        product={productBy(variantsOf)}
        owner={owner}
        onClose={() => setVariantsOf(null)}
        onSaved={showVariant}
        onAdded={reload}
        onSellingUnits={openSellingUnits}
      />
      <SellingUnitsDialog
        product={productBy(selling?.productId)}
        variantId={selling?.variantId}
        units={units}
        onClose={() => setSelling(null)}
        onSaved={showSold}
        onFirstPrice={onSale.ask}
      />
      <PutOnSaleDialog asked={onSale.asked} onClose={onSale.close} onSaved={showSold} />
      <StockTrackingDialog product={tracking.asked} onClose={tracking.close} onDone={tracking.done} />
      {lots.dialog}
      {owner && (
        <AddProduct
          open={adding}
          units={units ?? []}
          onClose={() => setAdding(false)}
          onAdded={(p) => {
            reload();
            setAdding(false);
            toast(`${p.name} added`);
          }}
        />
      )}
    </>
  );
}
