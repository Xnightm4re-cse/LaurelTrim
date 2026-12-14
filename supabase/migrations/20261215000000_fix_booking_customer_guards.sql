-- 20261215000000_fix_booking_customer_guards.sql:
-- Enforce explicit non-NULL customer guards for quotes, bookings, and reschedules while keeping
-- NULL-customer general availability browsing for authorized staff (schedule.manage).

-- 1. Defense-in-depth guard in private.quote so NULL customer never produces a misleading tier error
create or replace function private.quote(s services,c uuid,promo text) returns jsonb language plpgsql stable set search_path=public,pg_temp as $$
declare terms jsonb; p promo_codes; discount numeric:=0; promotion numeric:=0; used int; free boolean:=false;
begin
 perform private.must(c is not null,'Choose a customer before requesting a quote');
 terms:=private.terms(c);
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

-- 2. Require a concrete branch customer in public.booking_quote
create or replace function public.booking_quote(input jsonb) returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare c uuid:=private.booking_customer(input); s services;
begin
 perform private.must(c is not null,'Choose a customer before requesting a quote');
 select * into strict s from services where id=(input->>'service_id')::uuid and active and branch_id=private.branch();
 return private.quote(s,c,input->>'promo');
end $$;

-- 3. Guard reschedule slot lookup when appointment_id is supplied without a customer_id
create or replace function public.available_slots(input jsonb) returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare c uuid:=private.booking_customer(input); s services; a appointments; result jsonb;
begin
 select * into strict s from services where id=(input->>'service_id')::uuid and active and branch_id=private.branch();
 if input->>'appointment_id' is null and c is not null then
  perform private.must(private.tier_rank(private.terms(c)->>'tier')>=private.tier_rank(s.minimum_tier),'This service requires a higher membership tier');
 end if;
 if input->>'appointment_id' is not null then
  perform private.must(c is not null,'Choose a customer for this booking');
  select * into strict a from appointments where id=(input->>'appointment_id')::uuid and customer_id=c and status in ('pending','confirmed')
   and exists(select from appointment_services x where x.appointment_id=appointments.id and x.service_id=s.id);
 end if;
 select coalesce(jsonb_agg(q order by q.starts_at),'[]') into result from
 (select distinct on (v.starts_at) v.starts_at,v.ends_at from private.slots(s,c,(input->>'date')::date,(input->>'employee_id')::uuid,a.id,
 (select x.minutes from appointment_services x where x.appointment_id=a.id limit 1)) v order by v.starts_at,v.employee_id) q;
 return result;
end $$;

-- 4. Require a concrete branch customer in private.change_booking for book and reschedule
create or replace function private.change_booking(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare c uuid; s services; a appointments; e employees; b branches; q jsonb; t timestamptz; finish timestamptz; d date; target text; old_employee uuid; mins int;
begin
 select * into strict b from branches where id=private.branch();
 if action in ('book','reschedule') then
  c:=private.booking_customer(i);
  perform private.must(c is not null,'Choose a customer for this booking');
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
