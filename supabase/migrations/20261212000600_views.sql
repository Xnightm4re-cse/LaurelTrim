create view private.revenue_events as
 select p.id as payment_id,p.branch_id,p.paid_at as happened,p.amount as amount from payments p where p.paid_at is not null
 union all select p.id,p.branch_id,r.created_at,-r.amount from refunds r join payments p on p.id=r.payment_id;
create function private.report(b uuid,first_day date,last_day date) returns jsonb language plpgsql stable set search_path=public,pg_temp as $$
declare tz text; lo timestamptz; hi timestamptz; revenue numeric; receipts numeric; costs numeric; payroll numeric; commissions numeric; supplies numeric;
begin
 perform private.require('finance.read',b);
 perform private.must(last_day between first_day and first_day+366,'Choose a report period up to one year');
 select timezone into tz from branches where id=b; lo:=first_day::timestamp at time zone tz; hi:=(last_day+1)::timestamp at time zone tz;
 select coalesce(sum(e.amount) filter(where p.gift_card_id is null),0),coalesce(sum(e.amount) filter(where p.method<>'gift_card'),0)
 into revenue,receipts from private.revenue_events e join payments p on p.id=e.payment_id where e.branch_id=b and e.happened>=lo and e.happened<hi;
 select coalesce(sum(amount),0) into costs from expenses where branch_id=b and spent_on between first_day and last_day;
 select coalesce(sum(s.amount),0) into payroll from salary_records s join employees e on e.id=s.employee_id where e.branch_id=b and s.paid_on between first_day and last_day;
 select coalesce(sum(cm.amount),0) into commissions from employee_commissions cm join employees e on e.id=cm.employee_id where e.branch_id=b and cm.created_at>=lo and cm.created_at<hi;
 select coalesce(sum(-m.delta*m.unit_cost),0) into supplies from inventory_movements m join products p on p.id=m.product_id
 where p.branch_id=b and m.kind='usage' and m.created_at>=lo and m.created_at<hi;
 return jsonb_build_object('revenue',revenue,'receipts',receipts,'expenses',costs,'salaries',payroll,'commissions',commissions,'supplies',supplies,
 'lifetime_revenue',(select coalesce(sum(e.amount),0) from private.revenue_events e join payments pay on pay.id=e.payment_id where e.branch_id=b and pay.gift_card_id is null),
 'current_month_revenue',(select coalesce(sum(e.amount),0) from private.revenue_events e join payments pay on pay.id=e.payment_id where e.branch_id=b and pay.gift_card_id is null and e.happened>=date_trunc('month',now() at time zone tz) at time zone tz),
 'profit',revenue-costs-payroll-commissions-supplies,'customers',(select count(*) from customers where branch_id=b),
 'new_customers',(select count(*) from customers where branch_id=b and created_at>=lo and created_at<hi),
 'active_memberships',(select count(*) from subscriptions s join customers c on c.id=s.customer_id where c.branch_id=b and status='active' and expires_at>now()),
 'appointments',(select count(*) from appointments where branch_id=b and starts_at>=lo and starts_at<hi),
 'completed',(select count(*) from appointments where branch_id=b and starts_at>=lo and starts_at<hi and status='completed'),
 'cancelled',(select count(*) from appointments where branch_id=b and starts_at>=lo and starts_at<hi and status='cancelled'),
 'pending',(select coalesce(sum(amount),0) from payments where branch_id=b and status='pending'),
 'low_stock',(select count(*) from products where branch_id=b and quantity<=minimum),
 'daily',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select (e.happened at time zone tz)::date as label,sum(e.amount) as value from private.revenue_events e join payments p on p.id=e.payment_id where e.branch_id=b and p.gift_card_id is null and e.happened>=lo and e.happened<hi group by 1 order by 1) rows_),
 'monthly',(select coalesce(jsonb_agg(to_jsonb(z)),'[]') from
 (select to_char(e.happened at time zone tz,'YYYY-MM') as label,sum(e.amount) as value from private.revenue_events e join payments p on p.id=e.payment_id
 where e.branch_id=b and p.gift_card_id is null and e.happened>=lo and e.happened<hi group by 1 order by 1) z),
 'popularity',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select x.name as label,count(*) as value from appointments a join appointment_services x on x.appointment_id=a.id where a.branch_id=b and a.status='completed' and a.starts_at>=lo and a.starts_at<hi group by 1 order by 2 desc limit 10) rows_),
 'service_revenue',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select s.name as label,sum(e.amount) as value from private.revenue_events e join payments p on p.id=e.payment_id join appointment_services s on s.appointment_id=p.appointment_id where e.branch_id=b and e.happened>=lo and e.happened<hi group by 1 order by 2 desc) rows_),
 'team',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select e.display_name as label,count(*) as value from appointments a join employees e on e.id=a.employee_id where a.branch_id=b and a.status='completed' and a.starts_at>=lo and a.starts_at<hi group by e.id order by 2 desc) rows_),
 'distribution',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select private.terms(c.id)->>'tier' as label,count(*) as value from customers c where c.branch_id=b group by 1 order by 1) rows_),
 'retention',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select case when exists(select from appointments prev where prev.customer_id=served.customer_id and prev.status='completed' and prev.starts_at<lo) then 'Returning' else 'First visit' end as label,count(*) as value from (select distinct customer_id from appointments where branch_id=b and status='completed' and starts_at>=lo and starts_at<hi) served group by 1) rows_));
end $$;

create function public.salon_view(section text,input jsonb default '{}') returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); c uuid:=private.customer(); emp uuid:=private.employee(); who uuid:=auth.uid(); eid uuid; cid uuid; today date;
 f date; t date; tz text; off_n int:=greatest(0,coalesce((input->>'page')::int,0))*50; term jsonb; srch text:=left(coalesce(input->>'search',''),120);
begin
 perform private.must(who is not null and b is not null,'Active salon account required');
 select timezone into tz from branches where id=b; today:=(now() at time zone tz)::date;
 f:=coalesce((input->>'from')::date,today); t:=coalesce((input->>'to')::date,f);
 if section='identity' then
  return jsonb_build_object('profile',(select to_jsonb(p) from profiles p where id=who),'branch',(select to_jsonb(br) from branches br where id=b),
   'customer',(select to_jsonb(u) from customers u where id=c),'terms',private.terms(c),'points',coalesce((select points from loyalty_accounts where customer_id=c),0),
   'staff',(select jsonb_build_object('id',e.id,'name',e.display_name,'employee_code',e.employee_code,'designation',e.designation,
    'salary',case when private.allowed('salary.self',b) or private.allowed('staff.manage',b) then e.salary end) from employees e where id=emp),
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
  return jsonb_build_object('customers',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select u.id,u.display_name,u.created_at,case when private.allowed('crm.manage',b) then pr.phone end as phone,
   case when private.allowed('crm.manage',b) then pr.email end as email,case when private.allowed('crm.manage',b) then u.preferences end as preferences,
   private.terms(u.id)->>'tier' as tier,case when private.allowed('crm.manage',b) then l.points end as points,
   (select max(a.starts_at) from appointments a where a.customer_id=u.id and a.status='completed') as last_visit
   from customers u left join profiles pr on pr.id=u.profile_id left join loyalty_accounts l on l.customer_id=u.id where u.branch_id=b
   and (u.display_name ilike '%'||srch||'%' or u.id::text=srch or u.card_number::text=srch or (private.allowed('crm.manage',b) and (pr.phone=srch or lower(pr.email)=lower(srch))))
   and (input->>'inactive_days' is null or (u.created_at < now()-make_interval(days=>(input->>'inactive_days')::int)
    and not exists(select from appointments a where a.customer_id=u.id and a.status='completed' and a.starts_at>=now()-make_interval(days=>(input->>'inactive_days')::int)))) order by u.display_name,u.id limit 50 offset off_n) rows_));
 elsif section='team' then
  perform private.require('staff.manage',b);
  return jsonb_build_object('employees',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select e.*,pr.phone,pr.email, (select role_code from employee_roles where employee_id=e.id limit 1) as role,
   array(select sk.name from employee_skills es join skills sk on sk.id=es.skill_id where es.employee_id=e.id) as skills
   from employees e join profiles pr on pr.id=e.profile_id where e.branch_id=b order by e.display_name) rows_),
   'roles',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select * from roles order by title) rows_),'permissions',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select r.code as role_code,p.code as permission from roles r cross join permissions p where private.permitted_role(r.code,p.code,b) order by 1,2) rows_));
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

revoke execute on function
 private.report(uuid,date,date),
 public.salon_view(text,jsonb)
 from public,anon,authenticated;
