import { payOnline } from "@/lib/order-page/pay";

export async function POST(_request: Request, ctx: RouteContext<"/order/[token]/orders/[id]/pay">) {
  const { token, id } = await ctx.params;
  return payOnline(token, id);
}
