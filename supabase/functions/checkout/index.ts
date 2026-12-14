import { bearer, body, env, HttpError, json, rpc, serve, uuid } from "../_shared/runtime.ts";
import { merchant, provider, sandbox } from "../_shared/merchant.ts";
import { providerUrl } from "../_shared/verification.mjs";
serve(async req => {
  const d = await body(req);
  const token = bearer(req);
  merchant();
  if (d.action === "refund") {
    const requestKey = uuid(d.request_id);
    const r = await rpc("refund_reserve", { pid: uuid(d.id), total: d.amount, reason: d.reason, request_key: requestKey }, token);
    if (r.already) return json({ status: r.state });
    const result = await provider("/validator/api/merchantTransIDvalidationAPI.php", { bank_tran_id: r.bank,
      refund_amount: String(d.amount), refund_remarks: String(d.reason).slice(0,150), refe_id: requestKey.replaceAll("-","").slice(0,28) });
    if (result.status !== "success" || !result.refund_ref_id) throw new HttpError(502, "Refund needs merchant reconciliation");
    await rpc("refund_submitted", { request_key: requestKey, provider_reference: result.refund_ref_id });
    return json({ status: "submitted" });
  }
  const invoice = await rpc("gateway_begin", { pid: uuid(d.id), channel: d.method }, token);
  if (invoice.url) return json({ url: providerUrl(invoice.url, sandbox()) });
  if (!await rpc("gateway_lease", { tx: invoice.transaction })) throw new HttpError(409,"Checkout is opening. Retry in a moment");
  const callback = env("SUPABASE_URL") + "/functions/v1/payment-callback";
  const channels: Record<string,string> = { bkash: "bkash", nagad: "nagad", card: "mastercard,visacard,amexcard" };
  const data: Record<string,string> = { total_amount: String(invoice.amount), currency: invoice.currency, tran_id: invoice.transaction,
    success_url: callback, fail_url: callback, cancel_url: callback, ipn_url: callback, shipping_method: "NO",
    product_name: "Laurel & Trim invoice", product_category: "Salon", product_profile: "non-physical-goods",
    cus_name: invoice.name, cus_email: invoice.email ?? "", cus_phone: invoice.phone ?? "", cus_add1: invoice.address,
    cus_city: invoice.city, cus_country: invoice.country };
  if (channels[invoice.method]) data.multi_card_name = channels[invoice.method];
  const session = await provider("/gwprocess/v4/api.php", data, true);
  if (session.status !== "SUCCESS") {
    if (session.status === "FAILED") await rpc("gateway_init_rejected", { tx: invoice.transaction });
    throw new HttpError(502,"Checkout unavailable. Check account contact details and merchant configuration");
  }
  const url = providerUrl(session.GatewayPageURL, sandbox());
  await rpc("gateway_saved", { tx: invoice.transaction, url });
  return json({ url });
});
