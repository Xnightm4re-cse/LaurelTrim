-- Realtime publishes invalidations. Updates are reloaded through authorized read projections.
create table public.salon_changes(
 audience text not null check(audience in ('account','catalog')), recipient uuid not null,
 changed_at timestamptz not null default clock_timestamp(), primary key(audience,recipient)
);
alter table public.salon_changes enable row level security;
revoke all on public.salon_changes from public,anon,authenticated;
grant select on public.salon_changes to authenticated;
create policy visible_salon_changes on public.salon_changes for select to authenticated using(
 private.branch() is not null and ((audience='account' and recipient=auth.uid()) or (audience='catalog' and recipient=private.branch()))
);
create function private.invalidate(scope text,recipient_id uuid) returns void language sql set search_path=public,pg_temp as $$
 insert into salon_changes(audience,recipient) select scope,recipient_id where recipient_id is not null
 on conflict(audience,recipient) do update set changed_at=clock_timestamp()
$$;
create function private.invalidate_team(b uuid,capability text) returns void language plpgsql set search_path=public,pg_temp as $$
begin
 perform private.invalidate('account',e.profile_id) from employees e where e.active and e.branch_id=b
 and exists(select from employee_roles er where er.employee_id=e.id and private.permitted_role(er.role_code,capability,b)) order by e.id;
end $$;
create function private.change_event() returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare row_data jsonb:=case when tg_op='DELETE' then to_jsonb(old) else to_jsonb(new) end;
 b uuid:=(row_data->>'branch_id')::uuid; c uuid:=(row_data->>'customer_id')::uuid; emp uuid:=(row_data->>'employee_id')::uuid;
begin
 if c is not null then
  perform private.invalidate('account',u.profile_id) from customers u where u.id=c;
  if b is null then select branch_id into b from customers where id=c; end if;
 end if;
 if emp is not null then
  perform private.invalidate('account',e.profile_id) from employees e where e.id=emp;
  if b is null then select branch_id into b from employees where id=emp; end if;
 end if;
 case
 when tg_table_name in ('services','promo_codes','membership_plans','membership_benefits','rewards') then perform private.invalidate('catalog',b);
 when tg_table_name='appointments' then
  if tg_op='UPDATE' and old.employee_id<>new.employee_id then perform private.invalidate('account',profile_id) from employees where id=old.employee_id; end if;
  perform private.invalidate_team(b,'schedule.manage');perform private.invalidate_team(b,'finance.read');
 when tg_table_name='payments' then perform private.invalidate_team(b,'cash.collect');perform private.invalidate_team(b,'finance.read');
 when tg_table_name='products' then perform private.invalidate_team(b,'stock.manage');
 when tg_table_name='employees' then perform private.invalidate('account',(row_data->>'profile_id')::uuid);
  if tg_op<>'UPDATE' or (to_jsonb(old)-array['salary','commission_pct','updated_at']) is distinct from (row_data-array['salary','commission_pct','updated_at']) then perform private.invalidate('catalog',b); end if;
 when tg_table_name in ('profiles','notifications') then perform private.invalidate('account',coalesce((row_data->>'profile_id')::uuid,(row_data->>'id')::uuid));
 when tg_table_name='support_tickets' then perform private.invalidate_team(b,'crm.manage');
 when tg_table_name='branch_role_permissions' then
  perform private.invalidate('account',e.profile_id) from employees e join employee_roles er on er.employee_id=e.id
   where e.branch_id=b and er.role_code=row_data->>'role_code' order by e.id;
 else null;
 end case;
 return null;
end $$;
revoke execute on function private.invalidate(text,uuid),private.invalidate_team(uuid,text),private.change_event() from public,anon,authenticated;
do $$ declare relation text; begin
 foreach relation in array array['appointments','services','promo_codes','membership_plans','membership_benefits','rewards','payments','products','employees',
  'profiles','notifications','subscriptions','employee_roles','employee_schedules','leave_requests','employee_attendance','loyalty_accounts','gift_cards','support_tickets','branch_role_permissions'] loop
  execute format('create trigger salon_changes after insert or update or delete on public.%I for each row execute function private.change_event()',relation);
 end loop;
 if exists(select from pg_publication where pubname='supabase_realtime') and not exists(select from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='salon_changes') then
  alter publication supabase_realtime add table public.salon_changes;
 end if;
end $$;
