import { api, bearer, body, digest, env, HttpError, json, rpc, serve, uuid } from "../_shared/runtime.ts";
serve(async req => {
  const d = await body(req);
  const key = env("SUPABASE_SERVICE_ROLE_KEY");
  if (d.action === "login") {
    const code = String(d.code ?? "").trim().toUpperCase().slice(0, 32);
    const ip = req.headers.get("x-forwarded-for")?.split(",").pop()?.trim() ?? "local";
    for (const [bucket, max] of [["employee:" + code, 12], ["network:" + ip, 80]] as const) {
      if (!await rpc("rate_take", { key_hash: await digest(bucket), maximum: max })) throw new HttpError(429, "Try again after 15 minutes");
    }
    const email = await rpc("staff_login_identity", { code });
    if (!email) throw new HttpError(401, "Check your Employee ID and password");
    const anon = env("SUPABASE_ANON_KEY");
    try { return json(await api("/auth/v1/token?grant_type=password", anon, anon, { email, password: d.password })); }
    catch (e) { if (e instanceof HttpError && e.status < 500) throw new HttpError(401, "Check your Employee ID and password"); throw e; }
  }
  const token = bearer(req);
  if (typeof d.password !== "string" || d.password.length < 10 || d.password.length > 128) throw new HttpError(400, "Use a password of 10–128 characters");
  if (d.action === "reset") {
    const target = await rpc("staff_authorize", { job: "reset", target: uuid(d.id) }, token);
    await api("/auth/v1/admin/users/" + uuid(target.profile_id), key, key, { password: d.password }, "PUT");
    return json({ updated: true });
  }
  if (d.action !== "create" || !String(d.name ?? "").trim()) throw new HttpError(400, "Employee details required");
  const requestKey = uuid(d.request_id);
  const auth = await rpc("staff_authorize", { job: "create", desired: d.role }, token);
  let profile = await rpc("staff_lookup", { actor: auth.actor, request_key: requestKey });
  if (!profile) {
    // A deterministic private login address makes concurrent provisioning retries converge.
    const email = (await digest(auth.actor + requestKey)) .slice(0, 40) + "@staff.laureltrim.invalid";
    try {
      const user = await api("/auth/v1/admin/users", key, key, { email, password: d.password, email_confirm: true,
        app_metadata: { salon_staff: true, created_by: auth.actor, request_key: requestKey }, user_metadata: { full_name: d.name } });
      profile = user.id;
    } catch (e) { profile = await rpc("staff_lookup", { actor: auth.actor, request_key: requestKey }); if (!profile) throw e; }
  }
  const { name, designation, email, phone, role, salary, commission_pct } = d;
  return json(await rpc("staff_finish", { profile, request_key: requestKey, details: { name, designation, email, phone, role, salary, commission_pct } }, token));
});
