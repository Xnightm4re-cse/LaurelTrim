import { env, HttpError } from "./runtime.ts";
export const sandbox = () => env("SSLCOMMERZ_MODE") === "sandbox";
export function merchant() {
  const mode = env("SSLCOMMERZ_MODE");
  if (!["sandbox","live"].includes(mode)) throw new HttpError(503,"Invalid merchant environment");
  return { origin: sandbox() ? "https://sandbox.sslcommerz.com" : "https://securepay.sslcommerz.com",
    store_id: env("SSLCOMMERZ_STORE_ID"), store_passwd: env("SSLCOMMERZ_STORE_PASSWORD") };
}
export async function provider(path: string, fields: Record<string,string>, post = false) {
  const { origin, store_id, store_passwd } = merchant();
  const params = new URLSearchParams({ ...fields, store_id, store_passwd, format: "json" });
  const response = await fetch(origin + path + (post ? "" : "?" + params), {
    method: post ? "POST" : "GET", body: post ? params : undefined, redirect: "error", signal: AbortSignal.timeout(15000) });
  if (!response.ok) throw new HttpError(502,"Payment provider unavailable");
  return response.json();
}
