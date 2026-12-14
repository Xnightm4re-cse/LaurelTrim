-- 20261216000000_track_a_launch_ops.sql:
-- Track A launch-critical daily shop fixes:
-- 1. Allow checked_in -> cancelled appointment transition gated strictly by schedule.manage
--    (preserving branch isolation, audit logging, Realtime invalidations, and slot/schedule release).
-- 2. Expose employees.photo_path in salon_view('identity')->'staff' for the staff Account screen.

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
  if a.status='checked_in' and target='cancelled' then
   perform private.require('schedule.manage',b.id);
  end if;
  perform private.must(private.allowed('schedule.manage',b.id) or (a.employee_id=private.employee() and private.allowed('service.perform',b.id) and target in ('in_progress','completed'))
   or (a.customer_id=private.customer() and target='cancelled' and a.starts_at>now()),'Permission denied');
  perform private.must((a.status='pending' and target in ('confirmed','cancelled')) or (a.status='confirmed' and target in ('checked_in','cancelled','no_show'))
    or (a.status='checked_in' and target in ('in_progress','cancelled')) or (a.status='in_progress' and target='completed'),'Invalid appointment transition');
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

create or replace function public.salon_view(section text,input jsonb default '{}') returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); c uuid:=private.customer(); emp uuid:=private.employee(); who uuid:=auth.uid(); eid uuid; cid uuid; today date;
 f date; t date; tz text; off_n int:=greatest(0,coalesce((input->>'page')::int,0))*50; term jsonb; srch text:=left(trim(coalesce(input->>'search','')),120);
 srch_phone text;
begin
 perform private.must(who is not null and b is not null,'Active salon account required');
 select timezone into tz from branches where id=b; today:=(now() at time zone tz)::date;
 f:=coalesce((input->>'from')::date,today); t:=coalesce((input->>'to')::date,f);
 srch_phone:=private.normalize_phone(srch);
 if section='identity' then
  return jsonb_build_object('profile',(select to_jsonb(p) from profiles p where id=who),'branch',(select to_jsonb(br) from branches br where id=b),
   'customer',(select to_jsonb(u) from customers u where id=c),'terms',private.terms(c),'points',coalesce((select points from loyalty_accounts where customer_id=c),0),
   'staff',(select jsonb_build_object('id',e.id,'name',e.display_name,'employee_code',e.employee_code,'designation',e.designation,'photo_path',e.photo_path,
    'salary',case when private.can_view_compensation(e.id,e.branch_id) then e.salary end) from employees e where id=emp),
   'permissions',(select coalesce(jsonb_agg(p.code),'[]') from permissions p where private.allowed(p.code,b)),
   'roles',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select r.code,r.title from employee_roles er join roles r on r.code=er.role_code where er.employee_id=emp) rows_),
   'unread',(select count(*) from notifications where profile_id=who and read_at is null));
 elsif section='catalog' then
  return jsonb_build_object('categories',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from service_categories order by name) rows_),
  'services',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select s.*,exists(select from favorite_services where customer_id=c and service_id=s.id) as favorite,
   (select count(*) from appointment_services x join appointments a on a.id=x.appointment_id where service_id=s.id and a.status='completed') as popularity,
   array(select skill_id from service_skills where service_id=s.id) as skills from services s where s.branch_id=b and (s.active or private.allowed('catalog.manage',b)) and (emp is not null or private.tier_rank(s.minimum_tier)<=private.tier_rank(private.terms(c)->>'tier')) order by s.featured desc,s.name) rows_),
  'stylists',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select e.id,e.display_name as name,e.designation,e.photo_path,exists(select from favorite_stylists where employee_id=e.id and customer_id=c) as favorite,
   array(select skill_id from employee_skills where employee_id=e.id) as skills from employees e where e.branch_id=b and e.active and exists(select from employee_schedules w where w.employee_id=e.id) and exists
   (select from employee_roles er where er.employee_id=e.id and private.permitted_role(er.role_code,'service.perform',b)) order by e.display_name) rows_),
  'offers',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select p.* from promo_codes p where branch_id=b and (private.allowed('plans.manage',b) or (active and now()>=starts_at and now()<ends_at and (tier is null or private.tier_rank(tier)<=private.tier_rank(private.terms(c)->>'tier')))) order by ends_at) rows_),
  'skills',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from skills order by name) rows_));
 elsif section='visits' then
  return jsonb_build_object('visits',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select a.id,a.starts_at,a.ends_at,a.status,a.total,a.customer_id,a.employee_id,a.acknowledged,
   case when emp is not null then a.notes end as notes,u.display_name as customer,e.display_name as stylist,x.name as service,x.service_id,
   rv.rating from appointments a join customers u on u.id=a.customer_id join employees e on e.id=a.employee_id join appointment_services x on x.appointment_id=a.id
   left join reviews rv on rv.appointment_id=a.id where a.branch_id=b and (a.customer_id=c or a.employee_id=emp or private.allowed('schedule.manage',b) or (private.allowed('crm.manage',b) and input?'customer_id'))
   and (input->>'own' is distinct from 'true' or a.employee_id=emp) and (input->>'customer_id' is null or a.customer_id=(input->>'customer_id')::uuid)
   and (input->>'from' is null or a.starts_at>=f::timestamp at time zone tz)
   and (input->>'to' is null or a.starts_at<(t+1)::timestamp at time zone tz)
   order by case when input->>'from' is not null then a.starts_at end asc,a.starts_at desc limit 50 offset off_n) rows_));
 elsif section='wallet' then
  return jsonb_build_object('rewards',(select coalesce(jsonb_agg(to_jsonb(r) order by r.points),'[]') from rewards r where r.branch_id=b and (r.active or private.allowed('plans.manage',b))),
   'vouchers',(select coalesce(jsonb_agg(to_jsonb(v)),'[]') from (select * from reward_vouchers where customer_id=c order by created_at desc limit 50 offset off_n) v),
   'plans',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select pl.*,mb.description from membership_plans pl join membership_benefits mb on mb.branch_id=pl.branch_id and mb.tier=pl.tier where pl.branch_id=b and (pl.active or private.allowed('plans.manage',b)) order by pl.tier,pl.months) rows_),
   'benefits',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from membership_benefits where branch_id=b order by tier) rows_),
   'subscriptions',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select s.*,case when status='active' and expires_at<=now() then 'expired' else status end as effective_status from subscriptions s where customer_id=c order by created_at desc limit 50 offset off_n) rows_),
   'payments',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select p.id,p.amount,p.currency,p.method,p.status,p.paid_at,p.created_at,p.appointment_id,p.subscription_id,p.gift_card_id,
   (p.subscription_id is null or sub.status='pending') as payable,
   u.display_name as customer,coalesce(x.name,(sub.terms->>'tier')||' membership','Gift card') as label,
   coalesce((select sum(amount) from refunds where payment_id=p.id),0) as refunded
   from payments p join customers u on u.id=p.customer_id left join appointment_services x on x.appointment_id=p.appointment_id left join subscriptions sub on sub.id=p.subscription_id
   where p.branch_id=b and (p.customer_id=c or private.allowed('cash.collect',b) or private.allowed('finance.read',b)) order by p.created_at desc limit 50 offset off_n) rows_),
   'cards',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select id,case when active then code end as code,face_value,balance,active from gift_cards where customer_id=c order by id limit 50 offset off_n) rows_),
   'points',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select points,reason,created_at from loyalty_transactions where customer_id=c order by created_at desc limit 50 offset off_n) rows_));
 elsif section='shift' then
  perform private.must(emp is not null,'Employee account required');
  return jsonb_build_object('attendance',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select a.*,e.display_name as name from employee_attendance a join employees e on e.id=a.employee_id where e.branch_id=b and (a.employee_id=emp or private.allowed('attendance.manage',b)) order by a.clock_in desc limit 50 offset off_n) rows_),
  'clocked_in',exists(select from employee_attendance where employee_id=emp and clock_out is null),
  'schedules',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select w.*,e.display_name as name from employee_schedules w join employees e on e.id=w.employee_id where e.branch_id=b and (e.id=emp or private.allowed('staff.manage',b)) order by w.weekday,w.opens) rows_),
  'leave',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select l.*,e.display_name as name from leave_requests l join employees e on e.id=l.employee_id where e.branch_id=b and (e.id=emp or private.allowed('attendance.manage',b)) order by l.created_at desc limit 50 offset off_n) rows_),
  'month_completed',(select count(*) from appointments where employee_id=emp and status='completed' and date_trunc('month',starts_at at time zone tz)=date_trunc('month',today::timestamp)),
  'commission',(select coalesce(sum(amount),0) from employee_commissions where employee_id=emp and date_trunc('month',created_at at time zone tz)=date_trunc('month',today::timestamp)));
 elsif section='people' then
  perform private.must(private.allowed('crm.manage',b) or private.allowed('schedule.manage',b),'Permission denied');
  return jsonb_build_object('customers',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select u.id,u.display_name,u.created_at,
   coalesce(nullif(trim(u.photo_path),''),nullif(trim(pr.photo_path),'')) as photo_path,
   case when private.allowed('crm.manage',b) then u.birthday end as birthday,
   case when private.allowed('crm.manage',b) then u.billing_address end as billing_address,
   case when private.allowed('crm.manage',b) then u.billing_city end as billing_city,
   case when private.allowed('crm.manage',b) then nullif(trim(coalesce(nullif(trim(u.phone),''),pr.phone)),'') end as phone,
   case when private.allowed('crm.manage',b) then nullif(lower(trim(coalesce(nullif(trim(u.email),''),pr.email))),'') end as email,
   case when private.allowed('crm.manage',b) then u.preferences end as preferences,
   private.terms(u.id)->>'tier' as tier,
   case when private.allowed('crm.manage',b) then l.points end as points,
   (select max(a.starts_at) from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed') as last_visit,
   case when private.allowed('crm.manage',b) then (
    select coalesce(sum(e.amount),0) from private.revenue_events e join payments pay on pay.id=e.payment_id
    where pay.customer_id=u.id and pay.branch_id=b and pay.gift_card_id is null
   ) end as total_spending,
   (select count(*) from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed') as total_visits
   from customers u left join profiles pr on pr.id=u.profile_id left join loyalty_accounts l on l.customer_id=u.id where u.branch_id=b
   and (srch='' or u.display_name ilike '%'||srch||'%' or u.id::text=srch or u.card_number::text=srch or (private.allowed('crm.manage',b) and (
    (srch_phone is not null and (private.normalize_phone(u.phone) ilike '%'||srch_phone||'%' or private.normalize_phone(pr.phone) ilike '%'||srch_phone||'%'))
    or lower(coalesce(nullif(trim(u.email),''),pr.email,'')) ilike '%'||lower(srch)||'%'
   )))
   and (input->>'tier' is null or input->>'tier'='' or private.terms(u.id)->>'tier'=input->>'tier')
   and (input->>'inactive_days' is null or (u.created_at < now()-make_interval(days=>(input->>'inactive_days')::int)
    and not exists(select from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed' and a.starts_at>=now()-make_interval(days=>(input->>'inactive_days')::int)))) order by u.display_name,u.id limit 50 offset off_n) rows_));
 elsif section='team' then
  perform private.require('staff.manage',b);
  return jsonb_build_object('employees',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select e.id,e.profile_id,e.branch_id,e.employee_code,e.display_name,e.designation,e.joined,
   case when private.can_view_compensation(e.id,e.branch_id) then e.salary end as salary,
   case when private.can_view_compensation(e.id,e.branch_id) then e.commission_pct end as commission_pct,
   e.active,e.photo_path,e.created_at,e.updated_at,pr.phone,pr.email,
   (select role_code from employee_roles where employee_id=e.id limit 1) as role,
   array(select sk.name from employee_skills es join skills sk on sk.id=es.skill_id where es.employee_id=e.id) as skills
   from employees e join profiles pr on pr.id=e.profile_id where e.branch_id=b order by e.display_name) rows_),
   'roles',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from roles order by title) rows_),'permissions',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select r.code as role_code,p.code as permission from roles r cross join permissions p where private.permitted_role(r.code,p.code,b) order by 1,2) rows_));
 elsif section='payroll_roster' then
  perform private.require('finance.write',b);
  return jsonb_build_object('employees',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select e.id,e.display_name,e.employee_code,e.designation,e.active
   from employees e where e.branch_id=b order by e.active desc,e.display_name) rows_));
 elsif section='inventory' then perform private.require('stock.manage',b);
  return jsonb_build_object('products',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select p.*,s.name as supplier from products p left join suppliers s on s.id=p.supplier_id where p.branch_id=b order by p.quantity>p.minimum,p.name) rows_),
  'suppliers',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from suppliers where branch_id=b order by name) rows_),
  'movements',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select m.*,p.name from inventory_movements m join products p on p.id=m.product_id where p.branch_id=b order by m.created_at desc limit 50 offset off_n) rows_));
 elsif section='inbox' then
  return jsonb_build_object('notifications',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from notifications where profile_id=who order by created_at desc limit 50 offset off_n) rows_),
   'preferences',(select to_jsonb(n) from notification_preferences n where profile_id=who),
   'tickets',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select s.*,u.display_name as customer from support_tickets s join customers u on u.id=s.customer_id where u.branch_id=b and (u.id=c or private.allowed('crm.manage',b)) order by s.created_at desc limit 50 offset off_n) rows_),
   'reviews',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select r.rating,r.comment,r.created_at,u.display_name as customer from reviews r join customers u on u.id=r.customer_id where u.branch_id=b and (u.id=c or private.allowed('crm.manage',b)) order by r.created_at desc limit 50 offset off_n) rows_));
 elsif section='report' then return private.report(b,f,t);
 end if; raise exception 'Unknown view';
end $$;
