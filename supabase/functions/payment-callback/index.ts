import { HttpError, rpc, serve } from "../_shared/runtime.ts";
import { provider } from "../_shared/merchant.ts";
import { reconcile } from "../_shared/reconcile.ts";
import { verifiedSale } from "../_shared/verification.mjs";
serve(async req => {
  if (req.method !== "POST") throw new HttpError(405,"Use POST");
  const form = await req.formData();
  const tx = String(form.get("tran_id") ?? ""), val = String(form.get("val_id") ?? "");
  if (!/^[0-9a-f]{28}$/.test(tx) || val.length > 128) throw new HttpError(400,"Invalid payment reference");
  if (val) {
    const record = await provider("/validator/api/validationserverAPI.php", { val_id: val });
    let verified;
    try { verified = verifiedSale(record, tx, val); } catch { throw new HttpError(422,"Provider could not verify this payment"); }
    await rpc("gateway_verified", verified);
    return new Response("Payment verified. Return to Laurel & Trim and refresh your wallet.");
  }
  await reconcile(tx);
  return new Response("Return to Laurel & Trim to view the payment status.");
});
