export class HttpError extends Error {
  constructor(public status: number, message: string) { super(message); }
}
export function env(key: string): string {
  const value = Deno.env.get(key);
  if (!value) throw new HttpError(503, "This provider has not been configured");
  return value;
}
export const json = (value: unknown, status = 200) => Response.json(value, { status, headers: { "Cache-Control": "no-store" } });
export function serve(fn: (req: Request) => Promise<Response>) {
  Deno.serve(async req => {
    try { return await fn(req); }
    catch (e) {
      return json({ message: e instanceof HttpError ? e.message : "Service temporarily unavailable" }, e instanceof HttpError ? e.status : 503);
    }
  });
}
export async function body(req: Request) {
  if (req.method !== "POST") throw new HttpError(405, "Use POST");
  const text = await req.text();
  if (text.length > 20000) throw new HttpError(413, "Request too large");
  try { const obj = JSON.parse(text); if (obj && typeof obj === "object" && !Array.isArray(obj)) return obj; } catch { /* invalid input */ }
  throw new HttpError(400, "Invalid request");
}
export function bearer(req: Request): string {
  const match = /^Bearer (\S+)$/i.exec(req.headers.get("authorization") ?? "");
  if (!match) throw new HttpError(401, "Sign in required");
  return match[1];
}
export async function api(path: string, key: string, token: string, payload?: unknown, method?: string) {
  const response = await fetch(env("SUPABASE_URL") + path, { method: method ?? (payload === undefined ? "GET" : "POST"),
    headers: { "apikey": key, "Authorization": "Bearer " + token, "Content-Type": "application/json" },
    body: payload === undefined ? undefined : JSON.stringify(payload), signal: AbortSignal.timeout(15000) });
  if (!response.ok) {
    const err = await response.json().catch(() => ({}));
    throw new HttpError(response.status, err.code === "P0001" || err.code === "42501" ? err.message : "Request could not be authorized or completed");
  }
  const result = await response.text();
  return result ? JSON.parse(result) : null;
}
export function rpc(name: string, params: unknown, token?: string) {
  const key = token ? env("SUPABASE_ANON_KEY") : env("SUPABASE_SERVICE_ROLE_KEY");
  return api("/rest/v1/rpc/" + name, key, token ?? key, params);
}
export async function digest(value: string) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(hash), n => n.toString(16).padStart(2, "0")).join("");
}
export function uuid(value: unknown): string {
  if (typeof value !== "string" || !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(value)) throw new HttpError(400, "Invalid identifier");
  return value;
}
