export function minorUnits(value) {
  const text = String(value);
  if (!/^\d{1,12}(?:\.\d{1,2})?$/.test(text)) throw new Error("Invalid provider amount");
  const [whole, fraction = ""] = text.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
}
export function verifiedSale(record, tx, valId) {
  if (!["VALID", "VALIDATED"].includes(record.status) || record.tran_id !== tx || record.val_id !== valId ||
      record.currency !== "BDT" || String(record.risk_level) !== "0" || !record.bank_tran_id) throw new Error("Unverified transaction");
  minorUnits(record.amount);
  return { tx, total: String(record.amount), ccy: record.currency, validation: valId, bank: record.bank_tran_id };
}
export function providerUrl(value, sandbox) {
  const url = new URL(value);
  const host = sandbox ? "sandbox.sslcommerz.com" : "securepay.sslcommerz.com";
  if (url.protocol !== "https:" || url.hostname !== host || url.username || url.password || url.port) throw new Error("Invalid checkout address");
  return url.toString();
}
