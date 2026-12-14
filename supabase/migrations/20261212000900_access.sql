-- Explicit ACLs also cover installations with pre-existing Supabase default grants.
revoke all on private.devices,private.outbox,private.commands,private.login_limits,private.gateway_attempts,private.gateway_refund_requests,private.redemptions from public, anon, authenticated;


grant execute on function private.customer(),private.employee(),private.branch(),private.allowed(text,uuid),private.image_access(text,boolean) to authenticated;

grant execute on function public.salon_view(text,jsonb),public.salon_command(text,jsonb,uuid),public.booking_quote(jsonb),
 public.available_slots(jsonb),public.register_device(text,boolean),public.gateway_begin(uuid,text),
 public.refund_reserve(uuid,numeric,text,uuid),public.staff_authorize(text,uuid,text),public.staff_finish(uuid,uuid,jsonb) to authenticated;
grant execute on function public.gateway_lease(text),public.gateway_saved(text,text),public.gateway_verified(text,numeric,text,text,text),
 public.gateway_failed(text),public.refund_submitted(uuid,text),public.refund_jobs(),public.refund_resolve(uuid,boolean),
 public.staff_lookup(uuid,uuid),public.staff_login_identity(text),public.rate_take(text,int),public.salon_tick(),public.push_claim(),
 public.push_finish(uuid,text,boolean) to service_role;
