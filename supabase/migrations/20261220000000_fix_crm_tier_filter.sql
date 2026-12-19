-- 20261220000000_fix_crm_tier_filter.sql:
-- 1. Add private.effective_tier(uuid) resolving the customer's active paid subscription
--    tier (deterministic latest expires_at/created_at) or normalized desk-assigned
--    customers.membership_tier, defaulting to 'REGULAR' even if a benefit row is absent.
-- 2. Harden private.terms(uuid) with deterministic subscription ordering and a guaranteed
--    tier fallback so it never returns NULL for a valid customer row.
-- 3. Update public.salon_view('people') to filter by private.effective_tier(u.id), treat
--    blank / 'ALL' / 'ALL TIERS' as unfiltered, parse inactive_days safely without 22P02
--    (ignoring 0 or non-numeric input), and preserve all employee isolation, PII gating,
--    compensation privacy, and net revenue spending rules verbatim.

-- 1. Deterministic effective membership tier resolver
create or replace function private.effective_tier(c uuid) returns text
 language sql stable set search_path=public,pg_temp as $$
 select coalesce(
  (select upper(trim(nullif(s.terms->>'tier','')))
   from subscriptions s
   where s.customer_id=c and s.status='active' and now()>=s.starts_at and now()<s.expires_at
   order by s.expires_at desc, s.created_at desc limit 1),
  (select upper(trim(nullif(u.membership_tier,'')))
   from customers u
   where u.id=c),
  'REGULAR'
 )
$$;

revoke execute on function private.effective_tier(uuid) from public,anon,authenticated;

-- 2. Hardened terms resolver with deterministic subscription ordering and non-NULL tier fallback
create or replace function private.terms(c uuid) returns jsonb
 language sql stable set search_path=public,pg_temp as $$
 select coalesce(
  (select s.terms || jsonb_build_object('subscription_id',s.id,'expires_at',s.expires_at)
   from subscriptions s
   where s.customer_id=c and s.status='active' and now()>=s.starts_at and now()<s.expires_at
   order by s.expires_at desc, s.created_at desc limit 1),
  (select to_jsonb(b)
   from membership_benefits b
   join customers u on u.branch_id=b.branch_id
   where u.id=c and b.tier=upper(trim(coalesce(nullif(u.membership_tier,''),'REGULAR')))),
  (select jsonb_build_object('tier',upper(trim(coalesce(nullif(u.membership_tier,''),'REGULAR'))))
   from customers u
   where u.id=c)
 )
$$;

revoke execute on function private.terms(uuid) from public,anon,authenticated;

-- 3. Update public.salon_view preserving all sections and security invariants from 20261219000000
create or replace function public.salon_view(section text,input jsonb default '{}') returns jsonb
 language plpgsql stable security definer set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); c uuid:=private.customer(); emp uuid:=private.employee(); who uuid:=auth.uid(); eid uuid; cid uuid; today date;
 f date; t date; tz text; off_n int:=greatest(0,coalesce((input->>'page')::int,0))*50; term jsonb;
 srch text:=left(trim(coalesce(input->>'search','')),120);
 srch_esc text;
 srch_phone text;
 srch_phone_esc text;
 srch_digits text;
 srch_local text;
 tier_raw text:=upper(trim(coalesce(input->>'tier','')));
 tier_filter text:=case when tier_raw in ('','ALL','ALL TIERS') then null else tier_raw end;
 inactive_raw text:=trim(coalesce(input->>'inactive_days',''));
 inactive_filter int:=case when inactive_raw ~ '^[0-9]+$' then nullif(inactive_raw::int,0) else null end;
begin
 perform private.must(who is not null and b is not null,'Active salon account required');
 select timezone into tz from branches where id=b; today:=(now() at time zone tz)::date;
 f:=coalesce((input->>'from')::date,today); t:=coalesce((input->>'to')::date,f);
 srch_esc:=replace(replace(replace(srch,'\','\\'),'%','\%'),'_','\_');
 srch_phone:=private.normalize_phone(srch);
 srch_phone_esc:=replace(replace(replace(srch_phone,'\','\\'),'%','\%'),'_','\_');
 srch_digits:=private.phone_digits(srch);
 srch_local:=case
  when srch_digits like '880%' and length(srch_digits)>=12 then substr(srch_digits,4)
  when srch_digits like '0%' and length(srch_digits)>=10 then substr(srch_digits,2)
  else srch_digits
 end;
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
   private.effective_tier(u.id) as tier,
   case when private.allowed('crm.manage',b) then l.points end as points,
   (select max(a.starts_at) from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed') as last_visit,
   case when private.allowed('crm.manage',b) then (
    select coalesce(sum(e.amount),0) from private.revenue_events e join payments pay on pay.id=e.payment_id
    where pay.customer_id=u.id and pay.branch_id=b and pay.gift_card_id is null
   ) end as total_spending,
   (select count(*) from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed') as total_visits
   from customers u left join profiles pr on pr.id=u.profile_id left join loyalty_accounts l on l.customer_id=u.id
   where u.branch_id=b
   and (u.profile_id is null or not exists(select 1 from public.employees e where e.profile_id=u.profile_id))
   and (srch=''
    or u.display_name ilike '%'||srch_esc||'%' escape '\'
    or u.id::text=srch
    or u.card_number::text=srch
    or (private.allowed('crm.manage',b) and (
     (srch_phone_esc is not null and srch_digits is not null and (
      private.normalize_phone(u.phone) ilike '%'||srch_phone_esc||'%' escape '\'
      or private.normalize_phone(pr.phone) ilike '%'||srch_phone_esc||'%' escape '\'
     ))
     or (srch_digits is not null and (
      private.phone_digits(u.phone) like '%'||srch_digits||'%'
      or private.phone_digits(pr.phone) like '%'||srch_digits||'%'
      or (srch_local is not null and (
       private.phone_digits(u.phone) like '%'||srch_local||'%'
       or private.phone_digits(pr.phone) like '%'||srch_local||'%'
      ))
     ))
     or lower(coalesce(nullif(trim(u.email),''),pr.email,'')) ilike '%'||lower(srch_esc)||'%' escape '\'
    )))
   and (tier_filter is null or private.effective_tier(u.id)=tier_filter)
   and (inactive_filter is null or (u.created_at < now()-make_interval(days=>inactive_filter)
    and not exists(select from appointments a where a.customer_id=u.id and a.branch_id=b and a.status='completed' and a.starts_at>=now()-make_interval(days=>inactive_filter))))
   order by u.display_name,u.id limit 50 offset off_n) rows_));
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

revoke execute on function public.salon_view(text,jsonb) from public,anon,authenticated;
grant execute on function public.salon_view(text,jsonb) to authenticated;
