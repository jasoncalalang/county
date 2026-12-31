"use client";
// What the day's production run takes of each ingredient (plan PI13), printed with it. Not there for a
// day whose products have no recipe, nor where the API is of a release before recipes.
import { useId } from "react";
import type { ProductionRunView } from "@/lib/api-types";
import { neededFor } from "@/lib/dashboard/production";
import { ingredientsOfDay, ingredientText } from "@/lib/dashboard/recipes";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";

/** `everyBranch`: the day is of all of them, and no one stock is its own. */
export function IngredientsNeeded({ run, everyBranch }: { run: ProductionRunView; everyBranch: boolean }) {
  const heading = useId();
  const day = ingredientsOfDay(run);
  if (!day) return null;
  return (
    <section className={ui.report} aria-labelledby={heading}>
      <h2 id={heading} className={ui.heading}>
        {neededFor(run)}
      </h2>
      <ul className={ui.sellingUnits}>
        {day.needs.map((needed) => (
          <li key={needed.variantId}>
            <strong>{lineName(needed.productName, needed.variantLabel)}</strong>
            <span className={needed.shortBy ? ui.warnText : undefined}>{ingredientText(needed, everyBranch)}</span>
          </li>
        ))}
      </ul>
      {day.without.length > 0 && <p className={ui.small}>Not counted, for want of a recipe: {day.without.join(", ")}</p>}
    </section>
  );
}
