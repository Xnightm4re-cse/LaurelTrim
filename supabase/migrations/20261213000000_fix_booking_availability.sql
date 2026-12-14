-- 20261213000000_fix_booking_availability.sql: Fix slot availability calculation for management desk and NULL-customer staff queries

-- 1. Fix private.booking_customer to handle NULL customer_id when staff views availability
create or replace function private.booking_customer(input jsonb) returns uuid language plpgsql stable set search_path=public,pg_temp as $$
declare c uuid;
begin
 if input->>'customer_id' is not null and input->>'customer_id' <> '' then
  c:=(input->>'customer_id')::uuid;
 else
  c:=private.customer();
 end if;
 if c is not null then
  perform private.must(exists(select from customers where id=c and branch_id=private.branch()),'Choose a customer at this branch');
  if c is distinct from private.customer() then perform private.require('schedule.manage',private.branch()); end if;
 else
  -- Staff checking general slot availability without specifying a customer ID yet
  perform private.require('schedule.manage',private.branch());
 end if;
 return c;
end $$;

-- 2. Fix private.slots to handle c IS NULL gracefully when checking slot availability
create or replace function private.slots(s services,c uuid,d date,stylist uuid,skip_id uuid default null,booked_minutes int default null)
 returns table(employee_id uuid,starts_at timestamptz,ends_at timestamptz) language sql stable set search_path=public,pg_temp as $$
 with config as (select b.*,coalesce((case when c is not null then private.terms(c)->>'priority_days' end)::int,0) as extra from branches b where id=s.branch_id),
 times as (select distinct e.id, g.start_local at time zone b.timezone as t,
 make_interval(mins=>coalesce(booked_minutes,s.minutes)) as duration
 from config b join employees e on e.branch_id=b.id join employee_schedules w on w.employee_id=e.id
 cross join lateral generate_series(d+w.opens,d+w.closes-make_interval(mins=>coalesce(booked_minutes,s.minutes)),make_interval(mins=>b.slot_minutes)) g(start_local)
 where (stylist is null or e.id=stylist) and private.qualified(e,s) and w.weekday=extract(isodow from d)
 and d between (now() at time zone b.timezone)::date and (now() at time zone b.timezone)::date+b.booking_days+b.extra
 and not exists(select from leave_requests l where l.employee_id=e.id and l.status='approved' and d between l.starts and l.ends))
 select id,t,t+duration from times where t>=now() and not exists(select from appointments a
 where a.id is distinct from skip_id and a.status not in ('cancelled','no_show') and (a.employee_id=times.id or (c is not null and a.customer_id=c))
 and tstzrange(a.starts_at,a.ends_at,'[)') && tstzrange(t,t+duration,'[)')) order by t,id
$$;

-- 3. Update public.available_slots to skip customer membership check when c IS NULL
create or replace function public.available_slots(input jsonb) returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare c uuid:=private.booking_customer(input); s services; a appointments; result jsonb;
begin
 select * into strict s from services where id=(input->>'service_id')::uuid and active and branch_id=private.branch();
 if input->>'appointment_id' is null and c is not null then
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
