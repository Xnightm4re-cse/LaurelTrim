revoke create on schema public from public, anon, authenticated;
alter default privileges in schema public revoke execute on functions from public,anon,authenticated;
alter default privileges in schema private revoke execute on functions from public,anon,authenticated;
create function private.customer() returns uuid language sql stable security definer set search_path=public,pg_temp as $$
 select id from customers where profile_id=auth.uid() and not exists(select from employees where profile_id=auth.uid())
$$;
create function private.employee() returns uuid language sql stable security definer set search_path=public,pg_temp as $$
 select id from employees where profile_id=auth.uid() and active
$$;
create function private.branch() returns uuid language sql stable security definer set search_path=public,pg_temp as $$
 select coalesce((select branch_id from employees where id=private.employee()),(select branch_id from customers where id=private.customer()))
$$;
create function private.permitted_role(r text,p text,b uuid) returns boolean language sql stable security definer set search_path=public,pg_temp as $$
 select coalesce((select enabled from branch_role_permissions where branch_id=b and role_code=r and permission=p),
  exists(select from role_permissions where role_code=r and permission=p))
$$;
create function private.allowed(p text,b uuid) returns boolean language sql stable security definer set search_path=public,pg_temp as $$
 select exists(select from employees e join employee_roles er on er.employee_id=e.id where e.profile_id=auth.uid() and e.active and e.branch_id=b and private.permitted_role(er.role_code,p,b))
$$;
create function private.require(p text,b uuid) returns void language plpgsql stable set search_path=public,pg_temp as $$
begin if not private.allowed(p,b) then raise exception 'Permission denied' using errcode='42501'; end if; end $$;
create function private.must(ok boolean,msg text) returns void language plpgsql as $$
begin if ok is not true then raise exception '%',msg using errcode='P0001'; end if; end $$;
create function private.signup() returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare c uuid; b uuid; n text;
begin
 n:=left(coalesce(nullif(trim(new.raw_user_meta_data->>'full_name'),''),nullif(split_part(new.email,'@',1),''),'Salon member'),120);
 insert into profiles(id,full_name,email,phone) values(new.id,n,new.email,new.phone);
 insert into notification_preferences(profile_id) values(new.id);
 if coalesce(new.raw_app_meta_data->>'salon_staff','false') <> 'true' then
  select id into strict b from branches where slug='flagship';
  insert into customers(profile_id,display_name,branch_id) values(new.id,n,b) returning id into c;
  insert into loyalty_accounts(customer_id) values(c);
 end if;
 return new;
end $$;
create trigger salon_signup after insert on auth.users for each row execute function private.signup();
create function private.notify(who uuid,category text,heading text,message text,event text) returns void language plpgsql set search_path=public,pg_temp as $$
declare nid uuid;
begin
 if who is null or not exists(select from notification_preferences pref where profile_id=who and (to_jsonb(pref)->>category)::boolean) then return; end if;
 insert into notifications(profile_id,topic,title,body,event_key) values(who,category,heading,message,event)
 on conflict(profile_id,event_key) do nothing returning id into nid;
 if nid is not null then insert into private.outbox(notification_id,token) select nid,token from private.devices where profile_id=who; end if;
end $$;
create function private.notify_staff(b uuid,perm text,heading text,message text,event text) returns void language plpgsql set search_path=public,pg_temp as $$
begin
 perform private.notify(e.profile_id,'operations',heading,message,event) from employees e where e.branch_id=b and e.active and exists
 (select from employee_roles er where er.employee_id=e.id and private.permitted_role(er.role_code,perm,b));
end $$;
create function private.audit_row() returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare obj jsonb:=case when tg_op='DELETE' then to_jsonb(old) else to_jsonb(new) end;
begin insert into audit_logs(actor,operation,record_id,branch_id) values(auth.uid(),tg_table_name||'.'||lower(tg_op),
 coalesce(obj->>'id',obj->>'employee_id',obj->>'role_code',obj->>'tier'),coalesce((obj->>'branch_id')::uuid,private.branch()));
 if tg_op='DELETE' then return old; end if; return new; end $$;
do $$ declare t text; begin
 foreach t in array array['employees','employee_roles','role_permissions','branch_role_permissions','services','employee_schedules','employee_attendance','leave_requests',
 'membership_plans','membership_benefits','promo_codes','appointments','payments','refunds','inventory_movements','expenses','salary_records','subscriptions','branches'] loop
 if not exists(select from pg_trigger where tgname='audit_'||t) then execute format('create trigger %I after insert or update or delete on %I for each row execute function private.audit_row()', 'audit_'||t,t); end if;
 end loop;
end $$;

-- Expose a limited set of readable rows. All mutation rights are held by checked RPCs.
grant usage on schema private to authenticated;
grant execute on function private.customer(),private.employee(),private.branch(),private.allowed(text,uuid) to authenticated;
create policy own_profile on profiles for select using(id=auth.uid());
create policy own_customer on customers for select using(id=private.customer() or private.allowed('crm.manage',branch_id));
create policy staff_payroll on employees for select using((id=private.employee() and private.allowed('salary.self',branch_id)) or private.allowed('staff.manage',branch_id));
create policy local_catalog on services for select using(branch_id=private.branch() and (active or private.allowed('catalog.manage',branch_id)));
create policy local_appointments on appointments for select using(customer_id=private.customer() or employee_id=private.employee() or private.allowed('schedule.manage',branch_id));
create policy own_membership on subscriptions for select using(customer_id=private.customer());
create policy own_payments on payments for select using(customer_id=private.customer() or private.allowed('cash.collect',branch_id) or private.allowed('finance.read',branch_id));
create policy own_loyalty on loyalty_transactions for select using(customer_id=private.customer());
create policy own_inbox on notifications for select using(profile_id=auth.uid());
create policy own_attendance on employee_attendance for select using(employee_id=private.employee());
create policy local_inventory on products for select using(private.allowed('stock.manage',branch_id));
create policy own_commission on employee_commissions for select using(employee_id=private.employee());
create policy local_audit on audit_logs for select using(private.allowed('roles.manage',branch_id));
grant select on profiles,customers,employees,services,subscriptions,loyalty_transactions,notifications,employee_attendance,products,employee_commissions,audit_logs to authenticated;
-- Curated appointment and payment projections omit internal payroll terms and gateway references.
grant select(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,total) on appointments to authenticated;
grant select(id,customer_id,appointment_id,subscription_id,amount,currency,method,status,paid_at) on payments to authenticated;


insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
 values('salon-images','salon-images',false,5242880,array['image/jpeg','image/png','image/webp']) on conflict(id) do nothing;
create function private.image_access(path text,writing boolean) returns boolean language plpgsql stable security definer set search_path=public,pg_temp as $$
declare parts text[]:=string_to_array(path,'/');
begin
 if cardinality(parts)<>3 or parts[3]!~'^[a-zA-Z0-9._-]+$' then return false; end if;
 if parts[1]='profile' then return parts[2]=auth.uid()::text; end if;
 if parts[2] is distinct from private.branch()::text then return false; end if;
 if parts[1]='service' then return not writing or private.allowed('catalog.manage',private.branch()); end if;
 if parts[1]='team' then return not writing or private.allowed('staff.manage',private.branch()); end if;
 return false;
end $$;
grant execute on function private.image_access(text,boolean) to authenticated;
create policy salon_read on storage.objects for select to authenticated using(bucket_id='salon-images' and private.image_access(name,false));
create policy salon_insert on storage.objects for insert to authenticated with check(bucket_id='salon-images' and private.image_access(name,true));
create policy salon_update on storage.objects for update to authenticated using(bucket_id='salon-images' and private.image_access(name,true))
 with check(bucket_id='salon-images' and private.image_access(name,true));

revoke execute on function
 private.customer(),
 private.employee(),
 private.branch(),
 private.permitted_role(text,text,uuid),
 private.allowed(text,uuid),
 private.require(text,uuid),
 private.must(boolean,text),
 private.signup(),
 private.notify(uuid,text,text,text,text),
 private.notify_staff(uuid,text,text,text,text),
 private.audit_row(),
 private.image_access(text,boolean)
 from public,anon,authenticated;
grant execute on function private.customer(),private.employee(),private.branch(),private.allowed(text,uuid),private.image_access(text,boolean) to authenticated;
