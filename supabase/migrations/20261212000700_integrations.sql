create function public.staff_authorize(job text,target uuid default null,desired text default null) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare e employees;
begin
 perform private.require('staff.manage',private.branch());
 if job='reset' then e:=private.manage_employee(target); return jsonb_build_object('profile_id',e.profile_id);
 end if;
 perform private.must(job='create' and desired<>'owner' and exists(select from roles where code=desired and (not privileged or private.allowed('roles.manage',private.branch()))),'Role assignment restricted');
 return jsonb_build_object('actor',auth.uid(),'branch',private.branch());
end $$;
create function public.staff_lookup(actor uuid,request_key uuid) returns uuid language sql stable security definer set search_path=public,pg_temp as $$
 select id from auth.users where raw_app_meta_data->>'created_by'=actor::text and raw_app_meta_data->>'request_key'=request_key::text limit 1
$$;
create function public.staff_finish(profile uuid,request_key uuid,details jsonb) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare e employees; b uuid:=private.branch();
begin
 perform public.staff_authorize('create',null,details->>'role');
 perform private.must(public.staff_lookup(auth.uid(),request_key)=profile,'Invalid staff enrollment');
 perform 1 from profiles where id=profile for update;
 select * into e from employees where profile_id=profile;
 if e.id is null then
  insert into employees(profile_id,branch_id,display_name,designation,salary,commission_pct) values(profile,b,nullif(trim(details->>'name'),''),
   coalesce(details->>'designation',details->>'role'),coalesce((details->>'salary')::numeric,0),coalesce((details->>'commission_pct')::numeric,0)) returning * into e;
  insert into employee_roles values(e.id,details->>'role');
  update profiles set full_name=e.display_name,email=details->>'email',phone=details->>'phone' where id=profile;
 end if;
 return jsonb_build_object('id',e.id,'employee_code',e.employee_code);
end $$;
create function public.staff_login_identity(code text) returns text language sql stable security definer set search_path=public,pg_temp as $$
 select u.email from employees e join auth.users u on u.id=e.profile_id where e.active and e.employee_code=upper(trim(code))
$$;
create function public.rate_take(key_hash text,maximum int) returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare n int;
begin
 insert into private.login_limits as lim values(key_hash,now(),1) on conflict(bucket) do update set
 attempts=case when lim.window_at<=now()-interval '15 minutes' then 1 else lim.attempts+1 end,
 window_at=case when lim.window_at<=now()-interval '15 minutes' then now() else lim.window_at end returning attempts into n;
 return n<=maximum;
end $$;
create function public.register_device(device_token text,remove boolean default false) returns void language plpgsql security definer set search_path=public,pg_temp as $$
begin
 perform private.must(private.branch() is not null and length(device_token) between 20 and 4096,'Invalid device');
 perform pg_advisory_xact_lock(hashtextextended(device_token,0));
 if remove then delete from private.devices where token=device_token and profile_id=auth.uid();
 else
  delete from private.devices where token=device_token and profile_id<>auth.uid();
  insert into private.devices values(device_token,auth.uid(),now()) on conflict(token) do update set updated_at=now();
 end if;
end $$;
create function public.push_claim() returns jsonb language sql volatile security definer set search_path=public,pg_temp as $$
 with jobs as (select q.notification_id,q.token from private.outbox q join notifications n on n.id=q.notification_id
 join notification_preferences pref on pref.profile_id=n.profile_id where delivered_at is null and available_at<=now() and attempts<12
 and (to_jsonb(pref)->>n.topic)::boolean order by available_at limit 60 for update of q skip locked),
 claimed as (update private.outbox o set attempts=attempts+1,available_at=now()+interval '5 minutes' from jobs j
 where o.notification_id=j.notification_id and o.token=j.token returning o.notification_id,o.token)
 select coalesce(jsonb_agg(to_jsonb(c)||jsonb_build_object('profile_id',n.profile_id,'topic',n.topic)),'[]') from claimed c join notifications n on n.id=c.notification_id
$$;
create function public.push_finish(nid uuid,device_token text,invalid boolean) returns void language plpgsql security definer set search_path=public,pg_temp as $$
begin
 if invalid then delete from private.devices where token=device_token;
 else update private.outbox set delivered_at=now() where notification_id=nid and token=device_token; end if;
end $$;
create function public.salon_tick() returns void language plpgsql security definer set search_path=public,pg_temp as $$
declare a record; s record; emp record; m record; br record; subscriber record;
begin
 if not pg_try_advisory_xact_lock(867310012) then return; end if;
 for a in select ap.*,c.profile_id as customer_user,e.profile_id as staff_user,b.timezone from appointments ap join customers c on c.id=ap.customer_id
  join employees e on e.id=ap.employee_id join branches b on b.id=ap.branch_id where ap.status in ('pending','confirmed') and ap.starts_at between now() and now()+interval '24 hours' loop
  perform private.notify(a.customer_user,'bookings','Appointment reminder',to_char(a.starts_at at time zone a.timezone,'Dy HH24:MI'),a.id||'reminder'||a.starts_at);
  perform private.notify(a.staff_user,'bookings','Upcoming appointment',to_char(a.starts_at at time zone a.timezone,'Dy HH24:MI'),a.id||'reminder'||a.starts_at);
 end loop;
 for s in select sub.*,c.profile_id from subscriptions sub join customers c on c.id=sub.customer_id where sub.status='active' and sub.expires_at<=now()+interval '3 days' order by sub.id for update of sub skip locked loop
  perform private.notify(s.profile_id,'membership','Membership renewal due',s.terms->>'tier',s.id||'due'||s.expires_at);
  if s.expires_at<=now() then
   update subscriptions set status='expired' where id=s.id;
   if s.auto_renew and exists(select from membership_plans where id=s.plan_id and active) and not exists(select from subscriptions where customer_id=s.customer_id and status='pending') then
    perform private.renew_expired((select x from subscriptions x where x.id=s.id));
   end if;
  end if;
 end loop;
 for br in select *, (now() at time zone timezone)::date as local_day from branches loop
  for emp in select e.profile_id,w.opens from employee_schedules w join employees e on e.id=w.employee_id where e.branch_id=br.id and e.active and
   w.weekday=extract(isodow from br.local_day) and (br.local_day+w.opens) at time zone br.timezone between now() and now()+interval '1 hour'
   and not exists(select from leave_requests l where l.employee_id=e.id and l.status='approved' and br.local_day between l.starts and l.ends) loop
   perform private.notify(emp.profile_id,'operations','Shift reminder',emp.opens::text,'shift-'||br.local_day||emp.opens);
  end loop;
  for m in select id from customers where branch_id=br.id and to_char(birthday,'MM-DD')=to_char(br.local_day,'MM-DD') loop
   perform private.points(m.id,br.birthday_points,'Birthday reward','birthday-'||m.id||br.local_day);
  end loop;
  if extract(hour from now() at time zone br.timezone)=20 then
   perform private.notify_staff(br.id,'finance.read','Daily salon summary',
    (select count(*) from appointments ap where ap.branch_id=br.id and ap.status='completed' and (ap.starts_at at time zone br.timezone)::date=br.local_day)||' completed visits. Open Reports for financial details.',
    'daily-'||br.local_day);
  end if;
 end loop;
 delete from private.login_limits where window_at<now()-interval '1 day';
end $$;

-- The callback worker accepts only verified provider results. These functions are service-role only.
create function public.gateway_refund_target(pid uuid,total numeric) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare p payments;
begin
 select * into strict p from payments where id=pid and branch_id=private.branch();
 perform private.require('refund.manage',p.branch_id);
 perform private.must(p.bank_ref is not null and total>0 and total<=p.amount-coalesce((select sum(amount) from refunds where payment_id=pid),0),'Invalid gateway refund');
 return jsonb_build_object('bank',p.bank_ref,'currency',p.currency);
end $$;
create function public.gateway_refunded(pid uuid,total numeric,reason text,reference text) returns jsonb language sql security definer set search_path=public,pg_temp as $$
 select private.refund(pid,total,reason,reference)
$$;

grant execute on function public.salon_view(text,jsonb),public.salon_command(text,jsonb,uuid),public.available_slots(jsonb),public.booking_quote(jsonb),
 public.gateway_begin(uuid,text),public.gateway_refund_target(uuid,numeric),public.staff_authorize(text,uuid,text),public.staff_finish(uuid,uuid,jsonb),public.register_device(text,boolean) to authenticated;
grant execute on function public.gateway_saved(text,text),public.gateway_verified(text,numeric,text,text,text),public.gateway_refunded(uuid,numeric,text,text),
 public.staff_lookup(uuid,uuid),public.staff_login_identity(text),public.rate_take(text,int),public.salon_tick(),public.push_claim(),public.push_finish(uuid,text,boolean) to service_role;

revoke execute on function
 public.staff_authorize(text,uuid,text),
 public.staff_lookup(uuid,uuid),
 public.staff_finish(uuid,uuid,jsonb),
 public.staff_login_identity(text),
 public.rate_take(text,int),
 public.register_device(text,boolean),
 public.push_claim(),
 public.push_finish(uuid,text,boolean),
 public.salon_tick(),
 public.gateway_refund_target(uuid,numeric),
 public.gateway_refunded(uuid,numeric,text,text)
 from public,anon,authenticated;
