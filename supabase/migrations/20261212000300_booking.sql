create function private.terms(c uuid) returns jsonb language sql stable set search_path=public,pg_temp as $$
 select coalesce(
 (select s.terms || jsonb_build_object('subscription_id',s.id,'expires_at',s.expires_at) from subscriptions s
  where s.customer_id=c and s.status='active' and now()>=s.starts_at and now()<s.expires_at),
 (select to_jsonb(b) from membership_benefits b join customers u on u.branch_id=b.branch_id where u.id=c and b.tier='REGULAR'))
$$;
create function private.tier_rank(tier text) returns int language sql immutable as $$
 select case tier when 'REGULAR' then 1 when 'PREMIUM' then 2 when 'ELITE' then 3 else 0 end
$$;
create function private.booking_customer(input jsonb) returns uuid language plpgsql stable set search_path=public,pg_temp as $$
declare c uuid:=coalesce((input->>'customer_id')::uuid,private.customer());
begin
 perform private.must(exists(select from customers where id=c and branch_id=private.branch()),'Choose a customer at this branch');
 if c is distinct from private.customer() then perform private.require('schedule.manage',private.branch()); end if;
 return c;
end $$;
create function private.qualified(e employees,s services) returns boolean language sql stable set search_path=public,pg_temp as $$
 select e.active and e.branch_id=s.branch_id and exists(select from employee_roles er where er.employee_id=e.id and private.permitted_role(er.role_code,'service.perform',e.branch_id)) and not exists(select from service_skills required where required.service_id=s.id
 and not exists(select from employee_skills has where has.employee_id=e.id and has.skill_id=required.skill_id))
$$;
create function private.slots(s services,c uuid,d date,stylist uuid,skip_id uuid default null,booked_minutes int default null)
 returns table(employee_id uuid,starts_at timestamptz,ends_at timestamptz) language sql stable set search_path=public,pg_temp as $$
 with config as (select b.*,coalesce((private.terms(c)->>'priority_days')::int,0) as extra from branches b where id=s.branch_id),
 times as (select distinct e.id, g.start_local at time zone b.timezone as t,
 make_interval(mins=>coalesce(booked_minutes,s.minutes)) as duration
 from config b join employees e on e.branch_id=b.id join employee_schedules w on w.employee_id=e.id
 cross join lateral generate_series(d+w.opens,d+w.closes-make_interval(mins=>coalesce(booked_minutes,s.minutes)),make_interval(mins=>b.slot_minutes)) g(start_local)
 where (stylist is null or e.id=stylist) and private.qualified(e,s) and w.weekday=extract(isodow from d)
 and d between (now() at time zone b.timezone)::date and (now() at time zone b.timezone)::date+b.booking_days+b.extra
 and not exists(select from leave_requests l where l.employee_id=e.id and l.status='approved' and d between l.starts and l.ends))
 select id,t,t+duration from times where t>=now() and not exists(select from appointments a
 where a.id is distinct from skip_id and a.status not in ('cancelled','no_show') and (a.employee_id=times.id or a.customer_id=c)
 and tstzrange(a.starts_at,a.ends_at,'[)') && tstzrange(t,t+duration,'[)')) order by t,id
$$;
create function public.available_slots(input jsonb) returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare c uuid:=private.booking_customer(input); s services; a appointments; result jsonb;
begin
 select * into strict s from services where id=(input->>'service_id')::uuid and active and branch_id=private.branch();
 if input->>'appointment_id' is null then
  perform private.must(private.tier_rank(private.terms(c)->>'tier')>=private.tier_rank(s.minimum_tier),'This service requires a higher membership tier');
 end if;
 if input->>'appointment_id' is not null then
  select * into strict a from appointments where id=(input->>'appointment_id')::uuid and customer_id=c and status in ('pending','confirmed')
   and exists(select from appointment_services x where x.appointment_id=appointments.id and x.service_id=s.id);
 end if;
 select coalesce(jsonb_agg(q order by q.starts_at),'[]') into result from
 (select distinct on (v.starts_at) v.starts_at,v.ends_at from private.slots(s,c,(input->>'date')::date,(input->>'employee_id')::uuid,a.id,
 (select x.minutes from appointment_services x where x.appointment_id=a.id limit 1)) v order by v.starts_at,v.employee_id) q;
 return result;
end $$;
create function private.quote(s services,c uuid,promo text) returns jsonb language plpgsql stable set search_path=public,pg_temp as $$
declare terms jsonb:=private.terms(c); p promo_codes; discount numeric:=0; promotion numeric:=0; used int; free boolean:=false;
begin
 perform private.must(private.tier_rank(terms->>'tier')>=private.tier_rank(s.minimum_tier),'This service requires a higher membership tier');
 if s.discountable then discount:=round(s.price*coalesce((terms->>'discount_pct')::numeric,0)/100,2); end if;
 if s.id=(terms->>'complimentary_service')::uuid then
  select count(*) into used from appointments where customer_id=c and subscription_id is not distinct from (terms->>'subscription_id')::uuid
  and (subscription_id is not null or created_at>=date_trunc('month',now() at time zone (select timezone from branches where id=s.branch_id)) at time zone (select timezone from branches where id=s.branch_id))
  and (snapshot->>'complimentary')::boolean and status<>'cancelled';
  free:=used<(terms->>'complimentary_count')::int;
  if free then discount:=s.price; end if;
 end if;
 if nullif(trim(promo),'') is not null then
  select * into p from promo_codes where branch_id=s.branch_id and code=upper(trim(promo)) and active and now()>=starts_at and now()<ends_at
  and (tier is null or private.tier_rank(tier)<=private.tier_rank(terms->>'tier'));
  perform private.must(p.id is not null and s.discountable and (p.max_uses is null or p.max_uses>(select count(*) from appointments where promo_id=p.id and status<>'cancelled')),'Promotion is unavailable');
  promotion:=round((s.price-discount)*p.discount_pct/100,2);
 end if;
 return jsonb_build_object('list_price',s.price,'membership_discount',discount,'promotion_discount',promotion,'total',s.price-discount-promotion,
 'tier',terms->>'tier','points_per_unit',terms->'points_per_unit','subscription_id',terms->'subscription_id','promo_id',p.id,'complimentary',free);
end $$;
create function public.booking_quote(input jsonb) returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare c uuid:=private.booking_customer(input); s services;
begin select * into strict s from services where id=(input->>'service_id')::uuid and active and branch_id=private.branch();
 return private.quote(s,c,input->>'promo'); end $$;
create function private.change_booking(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare c uuid; s services; a appointments; e employees; b branches; q jsonb; t timestamptz; finish timestamptz; d date; target text; old_employee uuid; mins int;
begin
 select * into strict b from branches where id=private.branch();
 if action in ('book','reschedule') then
  c:=private.booking_customer(i);
  perform 1 from customers where id=c for update;
  if action='reschedule' then
   select * into strict a from appointments where id=(i->>'id')::uuid and customer_id=c and branch_id=b.id for update;
   perform private.must(a.status in ('pending','confirmed') and a.starts_at>now(),'This visit cannot be moved');
   select svc.* into strict s from services svc join appointment_services x on x.service_id=svc.id where x.appointment_id=a.id limit 1;
   select x.minutes into mins from appointment_services x where x.appointment_id=a.id limit 1;
   old_employee:=a.employee_id;
  else select * into strict s from services where id=(i->>'service_id')::uuid and active and branch_id=b.id for share;
  end if;
  perform private.must(s.active,'Service is unavailable');
  t:=(i->>'starts_at')::timestamptz; d:=(t at time zone b.timezone)::date;
  -- Serialize availability-affecting edits and assignments for this branch and day.
  perform pg_advisory_xact_lock(hashtextextended(b.id::text||d::text,0));
  select emp.* into e from private.slots(s,c,d,(i->>'employee_id')::uuid,a.id,mins) v join employees emp on emp.id=v.employee_id
   where v.starts_at=t order by emp.id limit 1 for update of emp;
  perform private.must(e.id is not null,'This time is no longer available');
  -- Recheck after acquiring the employee lock in case availability changed while waiting.
  perform private.must(exists(select from private.slots(s,c,d,e.id,a.id,mins) v where v.starts_at=t),'Availability changed');
  finish:=t+make_interval(mins=>coalesce(mins,s.minutes));
  if action='book' then
   perform 1 from promo_codes where branch_id=b.id and code=upper(trim(i->>'promo')) for update;
   q:=private.quote(s,c,i->>'promo');
   perform private.must((i->>'expected_total')::numeric=(q->>'total')::numeric,'Price changed. Review the new quote');
   insert into appointments(branch_id,customer_id,employee_id,starts_at,ends_at,snapshot,total,promo_id,subscription_id,status)
   values(b.id,c,e.id,t,finish,q||jsonb_build_object('commission_pct',e.commission_pct), (q->>'total')::numeric,
   (q->>'promo_id')::uuid,(q->>'subscription_id')::uuid,case when private.allowed('schedule.manage',b.id) and i->>'pending'='true' then 'pending' else 'confirmed' end)
   returning * into a;
   insert into appointment_services(appointment_id,service_id,name,list_price,minutes) values(a.id,s.id,s.name,s.price,s.minutes);
  else
   update appointments set employee_id=e.id,starts_at=t,ends_at=finish,acknowledged=false,
    snapshot=jsonb_set(snapshot,'{commission_pct}',to_jsonb(e.commission_pct)) where id=a.id returning * into a;
  end if;
 else
  select * into strict a from appointments where id=(i->>'id')::uuid and branch_id=b.id for update;
  if action='visit_note' or action='acknowledge' then
   perform private.must((a.employee_id=private.employee() and private.allowed('service.perform',b.id)) or private.allowed('schedule.manage',b.id),'Permission denied');
   if action='visit_note' then update appointments set notes=left(i->>'notes',2000) where id=a.id;
   else update appointments set acknowledged=true where id=a.id; end if;
   return jsonb_build_object('id',a.id);
  end if;
  target:=i->>'status';
  perform private.must(private.allowed('schedule.manage',b.id) or (a.employee_id=private.employee() and private.allowed('service.perform',b.id) and target in ('in_progress','completed'))
   or (a.customer_id=private.customer() and target='cancelled' and a.starts_at>now()),'Permission denied');
  perform private.must((a.status='pending' and target in ('confirmed','cancelled')) or (a.status='confirmed' and target in ('checked_in','cancelled','no_show'))
    or (a.status='checked_in' and target='in_progress') or (a.status='in_progress' and target='completed'),'Invalid appointment transition');
  if target in ('checked_in','no_show') then perform private.must((a.starts_at at time zone b.timezone)::date <= (now() at time zone b.timezone)::date,'Appointment is on a future date'); end if;
  update appointments set status=target where id=a.id returning * into a;
  if target='completed' then
   insert into payments(branch_id,customer_id,appointment_id,amount,currency) values(b.id,a.customer_id,a.id,a.total,b.currency);
   if a.total=0 then perform private.settle((select id from payments where appointment_id=a.id),'complimentary',null,null); end if;
  end if;
 end if;
 perform private.notify((select profile_id from customers where id=a.customer_id),'bookings','Appointment '||replace(a.status,'_',' '),
  to_char(a.starts_at at time zone b.timezone,'Dy DD Mon, HH24:MI'),a.id||action||a.starts_at||a.status||a.employee_id);
 perform private.notify((select profile_id from employees where id=a.employee_id),'bookings','Schedule updated',
  to_char(a.starts_at at time zone b.timezone,'Dy DD Mon, HH24:MI'),a.id||action||a.starts_at||a.status||a.employee_id);
 if old_employee is not null and old_employee<>a.employee_id then
  perform private.notify((select profile_id from employees where id=old_employee),'bookings','Visit reassigned','Your schedule has changed.',a.id::text||a.starts_at||a.employee_id);
 end if;
 perform private.notify_staff(b.id,'schedule.manage','Booking '||replace(a.status,'_',' '),to_char(a.starts_at at time zone b.timezone,'Dy DD Mon, HH24:MI'),a.id||action||a.starts_at||a.status||a.employee_id);
 return jsonb_build_object('id',a.id,'status',a.status,'total',a.total);
end $$;

revoke execute on function
 private.terms(uuid),
 private.tier_rank(text),
 private.booking_customer(jsonb),
 private.qualified(employees,services),
 private.slots(services,uuid,date,uuid,uuid,int),
 public.available_slots(jsonb),
 private.quote(services,uuid,text),
 public.booking_quote(jsonb),
 private.change_booking(text,jsonb)
 from public,anon,authenticated;
