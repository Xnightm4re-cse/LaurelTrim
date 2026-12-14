import { rpc } from "./runtime.ts";
import { provider } from "./merchant.ts";
import { verifiedSale } from "./verification.mjs";

type MerchantRecord = { tran_id: string; val_id?: string; status: string };

export async function reconcile(tx: string) {
  const status = await provider("/validator/api/merchantTransIDvalidationAPI.php", { tran_id: tx });
  const rows: MerchantRecord[] = Array.isArray(status.element) ? status.element : [];
  const records = rows.filter(r => r.tran_id === tx);
  const paid = records.find(r => ["VALID","VALIDATED"].includes(r.status) && r.val_id);
  if (paid?.val_id) {
    const record = await provider("/validator/api/validationserverAPI.php", { val_id: paid.val_id });
    await rpc("gateway_verified", verifiedSale(record,tx,paid.val_id));
  } else if (records.length && records.every(r => ["FAILED","CANCELLED","EXPIRED"].includes(r.status))) {
    await rpc("gateway_failed", { tx });
  }
}
