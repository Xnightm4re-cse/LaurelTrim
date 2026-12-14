alter table private.gateway_attempts add column lease_until timestamptz;
create function public.gateway_lease(tx text) returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
begin update private.gateway_attempts set lease_until=now()+interval '60 seconds' where id=tx and checkout_url is null and (lease_until is null or lease_until<now()); return found; end $$;
create table private.gateway_refund_requests(id uuid primary key, payment_id uuid not null references payments, amount numeric(14,2) not null check(amount>0), reason text not null,
 reference text unique, state text not null default 'reserved' check(state in ('reserved','submitted','complete','rejected')), created_at timestamptz not null default now());
create function public.refund_reserve(pid uuid,total numeric,reason text,request_key uuid) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare target jsonb; r private.gateway_refund_requests; in_flight numeric; remain numeric;
begin
 perform 1 from payments where id=pid for update;
 perform private.require('refund.manage',(select branch_id from payments where id=pid));
 select * into r from private.gateway_refund_requests where id=request_key;
 if found then perform private.must(r.payment_id=pid and r.amount=total and r.reason=refund_reserve.reason,'Request key conflict'); return jsonb_build_object('already',true,'state',r.state); end if;
 target:=public.gateway_refund_target(pid,total);
 select coalesce(sum(amount),0) into in_flight from private.gateway_refund_requests where payment_id=pid and state in ('reserved','submitted');
 select amount-coalesce((select sum(amount) from refunds where payment_id=pid),0) into remain from payments where id=pid;
 if exists(select from payments where id=pid and gift_card_id is not null) then
  select balance into remain from gift_cards where id=(select gift_card_id from payments where id=pid) for update;
 end if;
 perform private.must(total+in_flight<=remain and length(trim(reason))>0,'Refund exceeds available balance');
 insert into private.gateway_refund_requests(id,payment_id,amount,reason) values(request_key,pid,total,reason);
 return target;
end $$;
create function public.refund_submitted(request_key uuid,provider_reference text) returns void language sql security definer set search_path=public,pg_temp as $$
 update private.gateway_refund_requests set state='submitted',reference=provider_reference where id=request_key and state='reserved'
$$;
create function public.refund_jobs() returns jsonb language sql security definer set search_path=public,pg_temp as $$
 select coalesce(jsonb_agg(to_jsonb(r)),'[]') from (select q.*,p.bank_ref from private.gateway_refund_requests q join payments p on p.id=q.payment_id where q.state='submitted' order by q.created_at limit 50) r
$$;
create function public.refund_resolve(request_key uuid,success boolean) returns void language plpgsql security definer set search_path=public,pg_temp as $$
declare r private.gateway_refund_requests;
begin
 select * into strict r from private.gateway_refund_requests where id=request_key for update;
 if r.state<>'submitted' then return; end if;
 if success then perform private.refund(r.payment_id,r.amount,r.reason,r.reference); end if;
 update private.gateway_refund_requests set state=case when success then 'complete' else 'rejected' end where id=request_key;
end $$;
create function public.gateway_failed(tx text) returns void language plpgsql security definer set search_path=public,pg_temp as $$
declare p uuid;
begin select payment_id into p from private.gateway_attempts where id=tx;
 perform 1 from payments where id=p and paid_at is null for update;
 if found then delete from private.gateway_attempts where id=tx; update payments set status='failed' where id=p; end if;
end $$;
grant execute on function public.refund_reserve(uuid,numeric,text,uuid) to authenticated;
grant execute on function public.gateway_lease(text),public.gateway_failed(text),public.refund_submitted(uuid,text),public.refund_jobs(),public.refund_resolve(uuid,boolean) to service_role;

revoke execute on function
 public.gateway_lease(text),
 public.refund_reserve(uuid,numeric,text,uuid),
 public.refund_submitted(uuid,text),
 public.refund_jobs(),
 public.refund_resolve(uuid,boolean),
 public.gateway_failed(text)
 from public,anon,authenticated;

create function private.spendable(gid uuid) returns numeric language sql stable set search_path=public,pg_temp as $$
 select g.balance-coalesce((select sum(r.amount) from private.gateway_refund_requests r join payments p on p.id=r.payment_id
 where p.gift_card_id=gid and r.state in ('reserved','submitted')),0) from gift_cards g where g.id=gid
$$;
revoke execute on function private.spendable(uuid) from public,anon,authenticated;
