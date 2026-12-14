alter table private.gateway_attempts add column next_check timestamptz not null default now()+interval '10 minutes';
create function public.gateway_due() returns jsonb language sql security definer set search_path=public,pg_temp as $$
 with due as (select g.id from private.gateway_attempts g join payments p on p.id=g.payment_id
 where p.paid_at is null and g.next_check<=now() order by g.next_check limit 30 for update of g skip locked),
 claimed as (update private.gateway_attempts g set next_check=now()+interval '10 minutes' from due where g.id=due.id returning g.id)
 select coalesce(jsonb_agg(id),'[]') from claimed
$$;
revoke execute on function public.gateway_due() from public,anon,authenticated;
grant execute on function public.gateway_due() to service_role;

create function private.touch_record() returns trigger language plpgsql set search_path=pg_catalog,pg_temp as $$
begin new.updated_at:=now(); return new; end $$;
revoke execute on function private.touch_record() from public,anon,authenticated;
do $$ declare relation text; begin
 foreach relation in array array['profiles','customers','employees','services','appointments','subscriptions','products','payments','membership_plans','membership_benefits','branches','suppliers'] loop
  execute format('alter table public.%I add updated_at timestamptz not null default now()',relation);
  execute format('create trigger updated_at before update on public.%I for each row execute function private.touch_record()',relation);
 end loop;
end $$;
create function private.sync_auth_contact() returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
 if exists(select from customers where profile_id=new.id) then
  update profiles set email=new.email,phone=case when new.phone is distinct from old.phone then new.phone else phone end where id=new.id;
 end if;
 return new;
end $$;
revoke execute on function private.sync_auth_contact() from public,anon,authenticated;
create trigger salon_auth_contact after update of email,phone on auth.users for each row
 when (new.email is distinct from old.email or new.phone is distinct from old.phone) execute function private.sync_auth_contact();

create function public.gateway_init_rejected(tx text) returns void language plpgsql security definer set search_path=public,pg_temp as $$
declare p uuid;
begin
 select payment_id into p from private.gateway_attempts where id=tx;
 perform 1 from payments where id=p and paid_at is null for update;
 if found then delete from private.gateway_attempts where id=tx and checkout_url is null; end if;
end $$;
revoke execute on function public.gateway_init_rejected(text) from public,anon,authenticated;
grant execute on function public.gateway_init_rejected(text) to service_role;
