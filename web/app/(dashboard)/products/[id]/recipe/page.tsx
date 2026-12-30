"use client";
// What a product is made of (plan PI13), one recipe for each of its variants. The owner writes it; staff read it.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useState } from "react";
import type { ProductView, RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadRows } from "@/lib/dashboard/paging";
import { ingredientsFor, recipeLoadFailure, recipePath } from "@/lib/dashboard/recipes";
import { isOwner } from "@/lib/dashboard/roles";
import { useLoad } from "@/lib/dashboard/use-load";
import { lineName } from "@/lib/items";
import { RecipeForm } from "../../../_components/recipe-form";
import { Placeholder, useShell } from "../../../_components/shell";
import ui from "../../../../ui.module.css";

export default function RecipePage() {
  const { id } = useParams<{ id: string }>();
  const api = useApi();
  const { toast } = useShell();
  // No operation answers one product, and the whole list is what an ingredient is chosen from.
  const fetchProducts = useCallback(() => loadRows<ProductView>(api.get, "/products", {}, Infinity), [api]);
  const { data } = useLoad(fetchProducts, {
    enabled: api.ready,
    onError: () => toast("Could not load products, try again", "error"),
  });
  if (!data) return <Placeholder />;
  const product = data.items.find((each) => String(each.id) === id);
  return product ? <ProductRecipe key={product.id} product={product} products={data.items} /> : <Nothing heading="This product no longer exists" />;
}

function Nothing({ heading }: { heading: string }) {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>{heading}</h1>
      <Link href="/products" className={ui.primary}>
        Go to products
      </Link>
    </div>
  );
}

interface Props {
  product: ProductView;
  products: ProductView[];
}

function ProductRecipe({ product, products }: Props) {
  const variants = product.variants ?? [];
  const [variantId, setVariantId] = useState((variants.find(({ active }) => active) ?? variants[0])?.id);
  // An API release before variants names none, and has no recipe either.
  if (variantId === undefined) return <Nothing heading="Recipes are not available yet" />;

  return (
    <div className={ui.narrow}>
      <Link href="/products" className={ui.back}>
        ← Products
      </Link>
      <h1 className={`${ui.title} ${ui.note}`}>Recipe of {product.name}</h1>
      {variants.length > 1 && (
        <div className={ui.field} style={{ marginTop: 16 }}>
          <label htmlFor="recipe-variant" className={ui.label}>
            Variant
          </label>
          <select
            id="recipe-variant"
            value={variantId}
            onChange={(e) => setVariantId(variants.find((variant) => String(variant.id) === e.target.value)?.id ?? variantId)}
          >
            {variants.map(({ id, label, active }) => (
              <option key={id} value={id}>
                {active ? label : `${label} (retired)`}
              </option>
            ))}
          </select>
        </div>
      )}
      <VariantRecipe key={variantId} product={product} products={products} variantId={variantId} />
    </div>
  );
}

function VariantRecipe({ product, products, variantId }: Props & { variantId: number }) {
  const api = useApi();
  const { role } = useShell();
  const fetchRecipe = useCallback(() => api.get<RecipeView>(recipePath(product.id, variantId)), [api, product.id, variantId]);
  const { data: recipe, error, reload, replace } = useLoad(fetchRecipe, { enabled: api.ready });

  if (error) {
    return recipeLoadFailure(error) === "unavailable" ? (
      <h2 className={ui.heading}>Recipes are not available yet</h2>
    ) : (
      <>
        <p className={ui.fieldError} role="alert">
          The recipe could not be loaded.
        </p>
        <button type="button" className={ui.secondary} onClick={reload}>
          Try again
        </button>
      </>
    );
  }
  if (!recipe) return <Placeholder />;
  if (!isOwner(role)) return <WrittenRecipe recipe={recipe} />;
  return <RecipeForm recipe={recipe} ingredients={ingredientsFor(products, variantId)} onSaved={replace} />;
}

function WrittenRecipe({ recipe }: { recipe: RecipeView }) {
  if (recipe.yield === null) return <p>No recipe yet. The owner writes it.</p>;
  return (
    <>
      <p>
        A batch makes {recipe.yield} {recipe.unitName}
      </p>
      <ul className={ui.sellingUnits} aria-label="Ingredients">
        {recipe.lines.map((line) => (
          <li key={line.ingredientVariantId}>
            <span>{lineName(line.productName, line.variantLabel)}</span>
            <span className={ui.num}>
              {line.quantity} {line.unitName}
            </span>
            {!line.active && <span className={ui.small}>No longer in use</span>}
          </li>
        ))}
      </ul>
    </>
  );
}
