-- 20261221000000_owner_delete_customers_and_staff.sql:
-- 1. Allow appointments.employee_id to be NULL so deleting a staff member preserves
--    historical customer visits, payments, reviews, and shop revenue intact.
-- 2. Harden private.settle, private.refund, and public.salon_view('visits') to handle
--    historical appointments whose former stylist has been deleted.
-- 3. Add private.require_owner(uuid), private.parse_uuid_array(jsonb,text),
--    private.purge_customer_rows(uuid[]), and private.purge_profiles_and_auth(uuid[]).
-- 4. Add Owner-only 'customers_delete' and 'staff_delete' atomic batch/single delete
--    actions to private.operations with strict FK-safe ordering, explicit audit_logs
--    entries, and realtime salon_changes invalidations.

-- 1. Make appointments.employee_id nullable so historical visits survive staff deletion
alter table public.appointments alter column employee_id drop not null;

-- 2. Owner-only authorization helper (strictly requires active role_code = 'owner' on branch)
create or replace function private.require_owner(b uuid default private.branch()) returns uuid
 language plpgsql stable security definer set search_path=public,pg_temp as $$
declare emp_id uuid;
begin
 if auth.uid() is null or b is null then
  raise exception 'Owner privileges required' using errcode='42501';
 end if;
 select e.id into emp_id
 from public.employees e
 join public.employee_roles er on er.employee_id=e.id
 where e.profile_id=auth.uid()
  and e.branch_id=b
  and e.active
  and er.role_code='owner'
 limit 1;
 if emp_id is null then
  raise exception 'Owner privileges required' using errcode='42501';
 end if;
 return emp_id;
end $$;

revoke execute on function private.require_owner(uuid) from public,anon,authenticated;

-- 3. Strict JSON array -> deduplicated UUID[] parser (rejects empty/non-array/malformed elements)
create or replace function private.parse_uuid_array(raw jsonb,empty_msg text) returns uuid[]
 language plpgsql immutable set search_path=public,pg_temp as $$
declare elem text; out_ids uuid[]:=array[]::uuid[];
begin
 perform private.must(raw is not null and jsonb_typeof(raw)='array',empty_msg);
 for elem in select jsonb_array_elements_text(raw) loop
  elem:=trim(coalesce(elem,''));
  perform private.must(elem ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$','Invalid identifier');
  if not (elem::uuid = any(out_ids)) then
   out_ids:=array_append(out_ids,elem::uuid);
  end if;
 end loop;
 perform private.must(coalesce(cardinality(out_ids),0)>0,empty_msg);
 return out_ids;
end $$;

revoke execute on function private.parse_uuid_array(jsonb,text) from public,anon,authenticated;

-- 4. FK-safe customer subtree purge helper (shared by customers_delete & orphan staff customer cleanup)
create or replace function private.purge_customer_rows(target_ids uuid[]) returns void
 language plpgsql set search_path=public,pg_temp as $$
declare appt_ids uuid[]; sub_ids uuid[]; card_ids uuid[]; pay_ids uuid[];
begin
 if coalesce(cardinality(target_ids),0)=0 then return; end if;

 update public.customers set referred_by=null where referred_by=any(target_ids);

 select coalesce(array_agg(id),array[]::uuid[]) into appt_ids
  from public.appointments where customer_id=any(target_ids);
 select coalesce(array_agg(id),array[]::uuid[]) into sub_ids
  from public.subscriptions where customer_id=any(target_ids);
 select coalesce(array_agg(id),array[]::uuid[]) into card_ids
  from public.gift_cards where customer_id=any(target_ids);
 select coalesce(array_agg(id),array[]::uuid[]) into pay_ids
  from public.payments
  where customer_id=any(target_ids)
   or appointment_id=any(appt_ids)
   or subscription_id=any(sub_ids)
   or gift_card_id=any(card_ids);

 delete from private.gateway_refund_requests where payment_id=any(pay_ids);
 delete from private.gateway_attempts where payment_id=any(pay_ids);
 delete from private.redemptions where payment_id=any(pay_ids) or card_id=any(card_ids);
 delete from public.refunds where payment_id=any(pay_ids);
 delete from public.subscription_transactions where payment_id=any(pay_ids) or subscription_id=any(sub_ids);
 delete from public.employee_commissions where payment_id=any(pay_ids);
 delete from public.payments where id=any(pay_ids);

 delete from public.reviews where customer_id=any(target_ids) or appointment_id=any(appt_ids);
 delete from public.appointment_services where appointment_id=any(appt_ids);
 delete from public.appointments where id=any(appt_ids);

 delete from public.loyalty_transactions where customer_id=any(target_ids);
 delete from public.reward_vouchers where customer_id=any(target_ids);
 delete from public.loyalty_accounts where customer_id=any(target_ids);
 delete from public.gift_cards where id=any(card_ids);

 update public.subscriptions set parent_id=null where parent_id=any(sub_ids);
 delete from public.subscriptions where id=any(sub_ids);

 delete from public.support_tickets where customer_id=any(target_ids);
 delete from public.favorite_services where customer_id=any(target_ids);
 delete from public.favorite_stylists where customer_id=any(target_ids);

 delete from public.customers where id=any(target_ids);
end $$;

revoke execute on function private.purge_customer_rows(uuid[]) from public,anon,authenticated;

-- 5. FK-safe profile, notification, device, session, and auth.users purge helper
create or replace function private.purge_profiles_and_auth(target_profile_ids uuid[]) returns void
 language plpgsql set search_path=public,pg_temp as $$
declare notif_ids uuid[];
begin
 if coalesce(cardinality(target_profile_ids),0)=0 then return; end if;

 select coalesce(array_agg(id),array[]::uuid[]) into notif_ids
  from public.notifications where profile_id=any(target_profile_ids);

 update public.inventory_movements set actor=null where actor=any(target_profile_ids);

 delete from private.outbox
  where notification_id=any(notif_ids)
   or token in (select token from private.devices where profile_id=any(target_profile_ids));
 delete from private.devices where profile_id=any(target_profile_ids);
 delete from public.notifications where profile_id=any(target_profile_ids);
 delete from public.notification_preferences where profile_id=any(target_profile_ids);
 delete from public.profiles where id=any(target_profile_ids);
 delete from public.salon_changes where audience='account' and recipient=any(target_profile_ids);

 if to_regclass('auth.sessions') is not null then
  execute 'delete from auth.sessions where user_id = any($1)' using target_profile_ids;
 end if;
 delete from auth.users where id=any(target_profile_ids);
end $$;

revoke execute on function private.purge_profiles_and_auth(uuid[]) from public,anon,authenticated;

-- 6. Guard private.settle and private.refund when historical appointment has employee_id IS NULL
create or replace function private.settle(pid uuid,channel text,ref text,bank text) returns jsonb
 language plpgsql set search_path=public,pg_temp as $$
declare p payments; a appointments; sub subscriptions; start_time timestamptz; finish_time timestamptz; commission numeric; referee uuid;
begin
 select * into strict p from payments where id=pid for update;
 if p.paid_at is not null then
  perform private.must(p.method=channel and p.provider_ref is not distinct from ref,'This invoice was collected by a different tender');
  return jsonb_build_object('id',p.id,'status',p.status);
 end if;
 perform 1 from customers where id=p.customer_id for update;
 if channel in ('cash','complimentary','gift_card') then perform private.must(not exists(select from private.gateway_attempts where payment_id=pid),'Online checkout is already open'); end if;
 update payments set method=channel,provider_ref=ref,bank_ref=bank,paid_at=now(),status='successful' where id=pid;
 if p.appointment_id is not null then
  select * into strict a from appointments where id=p.appointment_id and status='completed';
  if a.employee_id is not null then
   commission:=round(p.amount*(a.snapshot->>'commission_pct')::numeric/100,2);
   insert into employee_commissions(employee_id,payment_id,amount,event_key) values(a.employee_id,p.id,commission,'sale-'||p.id);
  end if;
  perform private.points(p.customer_id,floor(p.amount*(a.snapshot->>'points_per_unit')::numeric)::int,'Completed visit','sale-'||p.id);
  if p.amount>0 then
   select referred_by into referee from customers where id=p.customer_id;
   if not exists(select from loyalty_transactions where customer_id=referee and event_key like 'referral-'||p.customer_id||'/%' group by customer_id having sum(points)>0) then
    perform private.points(referee,(select referral_points from branches where id=p.branch_id),'Customer referral','referral-'||p.customer_id||'/'||p.id);
   end if;
  end if;
 elsif p.subscription_id is not null then
  select * into strict sub from subscriptions where id=p.subscription_id and status='pending' for update;
  start_time:=now();
  if sub.parent_id is not null then select greatest(now(),expires_at) into start_time from subscriptions where id=sub.parent_id; end if;
  finish_time:=start_time+make_interval(months=>(sub.terms->>'months')::int);
  -- Prepaid renewal extends the existing term and preserves the current member's access.
  if start_time>now() then
   update subscriptions set expires_at=finish_time,auto_renew=sub.auto_renew where id=sub.parent_id and status='active';
   if found then update subscriptions set status='expired',starts_at=start_time,expires_at=finish_time where id=sub.id;
   else start_time:=now(); end if;
  end if;
  if start_time<=now() then
   update subscriptions set status=case when expires_at<=now() then 'expired' else 'cancelled' end, auto_renew=false
    where customer_id=p.customer_id and status='active';
   update subscriptions set status='active',starts_at=start_time,expires_at=start_time+make_interval(months=>(sub.terms->>'months')::int) where id=sub.id;
  end if;
  insert into subscription_transactions values(pid,sub.id,now());
  perform private.notify((select profile_id from customers where id=p.customer_id),'membership','Membership payment received',sub.terms->>'tier','plan-'||p.id);
 else update gift_cards set active=true,balance=face_value where id=p.gift_card_id;
 end if;
 perform private.notify((select profile_id from customers where id=p.customer_id),'operations','Receipt available',p.currency||' '||p.amount,'paid-'||p.id);
 perform private.notify_staff(p.branch_id,'cash.collect','Payment received',p.currency||' '||p.amount,'paid-'||p.id);
 return jsonb_build_object('id',p.id,'status','successful');
end $$;

revoke execute on function private.settle(uuid,text,text,text) from public,anon,authenticated;

create or replace function private.refund(pid uuid,v numeric,why text,ref text) returns jsonb
 language plpgsql set search_path=public,pg_temp as $$
declare p payments; a appointments; returned numeric; original numeric; posted numeric; original_points int; posted_points int; r uuid; card gift_cards;
begin
 select * into strict p from payments where id=pid for update;
 if ref is not null then select id into r from refunds where payment_id=pid and provider_ref=ref; if found then return jsonb_build_object('id',r); end if; end if;
 perform private.must(p.paid_at is not null and v>0 and round(v,2)=v and length(trim(why))>0,'Invalid refund');
 select coalesce(sum(amount),0)+v into returned from refunds where payment_id=pid;
 perform private.must(returned<=p.amount,'Refund exceeds the collected amount');
 if p.gift_card_id is not null then
  select * into strict card from gift_cards where id=p.gift_card_id for update;
  perform private.must(card.balance>=v,'Refund exceeds the unspent gift balance');
  update gift_cards set active=balance>v,balance=balance-v where id=card.id;
 end if;
 if p.subscription_id is not null then
  if returned=p.amount then update subscriptions set status='cancelled',auto_renew=false where id=p.subscription_id; end if;
 end if;
 insert into refunds(payment_id,amount,reason,provider_ref) values(pid,v,why,ref) returning id into r;
 update payments set status=case when returned=amount then 'refunded' else 'partially_refunded' end where id=pid;
 if p.method='gift_card' then update gift_cards set balance=balance+v,active=true where id=(select card_id from private.redemptions where payment_id=pid); end if;
 if p.appointment_id is not null then
  select * into strict a from appointments where id=p.appointment_id;
  if a.employee_id is not null then
   select amount into original from employee_commissions where event_key='sale-'||pid;
   if found then
    select coalesce(sum(amount),0) into posted from employee_commissions where payment_id=pid;
    insert into employee_commissions(employee_id,payment_id,amount,event_key) values(a.employee_id,pid,round(original*(p.amount-returned)/p.amount,2)-posted,'refund-'||r);
   end if;
  end if;
  original_points:=floor(p.amount*(a.snapshot->>'points_per_unit')::numeric)::int;
  select coalesce(sum(points),0) into posted_points from loyalty_transactions where customer_id=p.customer_id and
   (event_key='sale-'||pid or event_key in (select 'refund-'||id from refunds where payment_id=pid));
  perform private.points(p.customer_id,floor(original_points*(p.amount-returned)/p.amount)::int-posted_points,'Visit refund','refund-'||r);
 end if;
 if p.appointment_id is not null and returned=p.amount and not exists(select from payments where customer_id=p.customer_id and appointment_id is not null and amount>0 and status in ('successful','partially_refunded')) then
  perform private.points(l.customer_id,-sum(l.points)::int,'Referral refund','referral-'||p.customer_id||'/refund-'||r) from loyalty_transactions l
  where l.event_key like 'referral-'||p.customer_id||'/%' group by l.customer_id having sum(l.points)>0;
 end if;
 return jsonb_build_object('id',r);
end $$;

revoke execute on function private.refund(uuid,numeric,text,text) from public,anon,authenticated;

-- 7. Update public.salon_view('visits') to LEFT JOIN employees so historical visits remain visible after staff deletion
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
   case when emp is not null then a.notes end as notes,u.display_name as customer,
   coalesce(e.display_name,nullif(a.snapshot->>'former_stylist_name',''),'Former Staff') as stylist,
   x.name as service,x.service_id,
   rv.rating from appointments a join customers u on u.id=a.customer_id left join employees e on e.id=a.employee_id join appointment_services x on x.appointment_id=a.id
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

-- 8. Extend private.operations with Owner-only customers_delete & staff_delete actions
create or replace function private.operations(action text,i jsonb) returns jsonb
 language plpgsql set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); me uuid:=private.employee(); eid uuid:=(i->>'employee_id')::uuid; item uuid:=(i->>'id')::uuid;
 p products; e employees; svc services; leave_row leave_requests; role_name text; val numeric; rec uuid; c uuid; skill uuid;
 phone_input text; phone_norm text; email_input text; name_input text; bday date; tier_input text;
 owner_emp_id uuid; target_ids uuid[]; target_profile_ids uuid[]; orphan_cust_ids uuid[]; found_count int; summary_meta jsonb;
begin
 case action
 when 'customer_create' then
  perform private.require('crm.manage',b);
  name_input:=nullif(trim(i->>'name'),'');
  phone_input:=nullif(trim(i->>'phone'),'');
  phone_norm:=private.normalize_phone(phone_input);
  email_input:=nullif(lower(trim(i->>'email')),'');
  bday:=nullif(trim(i->>'birthday'),'')::date;
  tier_input:=coalesce(nullif(upper(trim(coalesce(i->>'membership_tier',i->>'tier',''))),''),'REGULAR');
  perform private.must(tier_input in ('REGULAR','PREMIUM','ELITE'),'Choose a valid membership tier');
  perform private.must(name_input is not null and phone_norm is not null,'Customer name and phone number are required');
  perform private.must(bday is null or bday<=current_date,'Check date of birth');
  perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_phone|'||phone_norm,0));
  if email_input is not null then perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_email|'||email_input,0)); end if;
  perform private.must(not private.customer_contact_exists(b,phone_input,email_input,null),'A customer with this phone number or email already exists');
  insert into customers(branch_id,display_name,phone,email,birthday,billing_address,billing_city,preferences,photo_path,membership_tier)
   values(b,name_input,phone_input,email_input,bday,nullif(trim(i->>'billing_address'),''),nullif(trim(i->>'billing_city'),''),coalesce(trim(i->>'preferences'),''),nullif(trim(i->>'photo_path'),''),tier_input)
   returning id into rec;
  insert into loyalty_accounts(customer_id) values(rec);
  return jsonb_build_object('id',rec,'tier',tier_input);
 when 'customer_edit' then
  perform private.require('crm.manage',b);
  c:=(i->>'id')::uuid;
  perform private.must(exists(
   select 1 from customers u where u.id=c and u.branch_id=b
    and (u.profile_id is null or not exists(select 1 from public.employees emp where emp.profile_id=u.profile_id))
  ),'Customer unavailable');
  phone_input:=nullif(trim(i->>'phone'),'');
  phone_norm:=private.normalize_phone(phone_input);
  email_input:=nullif(lower(trim(i->>'email')),'');
  if i?'birthday' then
   bday:=nullif(trim(i->>'birthday'),'')::date;
   perform private.must(bday is null or bday<=current_date,'Check date of birth');
  end if;
  if i?'phone' and phone_norm is not null then
   perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_phone|'||phone_norm,0));
   perform private.must(not private.customer_contact_exists(b,phone_input,null,c),'Another customer has this phone number');
  end if;
  if i?'email' and email_input is not null then
   perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_email|'||email_input,0));
   perform private.must(not private.customer_contact_exists(b,null,email_input,c),'Another customer has this email address');
  end if;
  if i?'membership_tier' or i?'tier' then
   tier_input:=coalesce(nullif(upper(trim(coalesce(i->>'membership_tier',i->>'tier',''))),''),'REGULAR');
   perform private.must(tier_input in ('REGULAR','PREMIUM','ELITE'),'Choose a valid membership tier');
   update subscriptions set status='cancelled',auto_renew=false
    where customer_id=c and status='active' and coalesce(terms->>'tier','')<>tier_input;
  end if;
  update customers set
   display_name=coalesce(nullif(trim(i->>'name'),''),display_name),
   phone=case when i?'phone' then case when phone_norm is not null then phone_input else null end else phone end,
   email=case when i?'email' then email_input else email end,
   birthday=case when i?'birthday' then bday else birthday end,
   billing_address=case when i?'billing_address' then nullif(trim(i->>'billing_address'),'') else billing_address end,
   billing_city=case when i?'billing_city' then nullif(trim(i->>'billing_city'),'') else billing_city end,
   preferences=case when i?'preferences' then coalesce(trim(i->>'preferences'),'') else preferences end,
   photo_path=case when i?'photo_path' then nullif(trim(i->>'photo_path'),'') else photo_path end,
   membership_tier=case when tier_input is not null then tier_input else membership_tier end
   where id=c and branch_id=b;
  rec:=c;
  if tier_input is not null then
   return jsonb_build_object('id',rec,'tier',tier_input);
  end if;
 when 'customer_membership_set' then
  perform private.must(private.allowed('crm.manage',b) or private.allowed('schedule.manage',b),'Permission denied');
  c:=(i->>'id')::uuid;
  tier_input:=upper(trim(coalesce(i->>'membership_tier',i->>'tier','')));
  perform private.must(tier_input in ('REGULAR','PREMIUM','ELITE'),'Choose a valid membership tier');
  perform 1 from customers u
   where u.id=c and u.branch_id=b
    and (u.profile_id is null or not exists(select 1 from public.employees emp where emp.profile_id=u.profile_id))
   for update;
  perform private.must(found,'Customer unavailable');
  update subscriptions set status='cancelled',auto_renew=false
   where customer_id=c and status='active' and coalesce(terms->>'tier','')<>tier_input;
  update customers set membership_tier=tier_input where id=c and branch_id=b;
  return jsonb_build_object('id',c,'tier',tier_input);
 when 'customers_delete' then
  perform private.require_owner(b);
  target_ids:=private.parse_uuid_array(i->'customer_ids','Select at least one customer to delete');

  -- Lock targeted customer rows in deterministic order to avoid deadlocks
  select count(*) into found_count from (
   select u.id from public.customers u
   where u.id=any(target_ids) and u.branch_id=b
   order by u.id for update
  ) locked;
  perform private.must(found_count=cardinality(target_ids),'One or more selected customers could not be found');

  perform private.must(
   not exists(
    select 1 from public.customers u
    join public.employees emp on emp.profile_id=u.profile_id
    where u.id=any(target_ids)
   ),
   'Staff accounts cannot be deleted from Customer CRM'
  );

  select coalesce(array_agg(u.profile_id),array[]::uuid[]) into target_profile_ids
   from public.customers u
   where u.id=any(target_ids) and u.profile_id is not null;

  select jsonb_build_object(
   'deleted_count',cardinality(target_ids),
   'customers',coalesce(jsonb_agg(jsonb_build_object(
    'id',u.id,
    'name',u.display_name,
    'phone',nullif(trim(coalesce(nullif(trim(u.phone),''),pr.phone)),'')
   ) order by u.display_name,u.id),'[]'::jsonb)
  ) into summary_meta
  from public.customers u
  left join public.profiles pr on pr.id=u.profile_id
  where u.id=any(target_ids) and u.branch_id=b;

  perform private.purge_customer_rows(target_ids);
  perform private.purge_profiles_and_auth(target_profile_ids);

  insert into public.audit_logs(actor,operation,record_id,branch_id)
   values(auth.uid(),'customers_delete',summary_meta::text,b);

  perform private.invalidate_team(b,'crm.manage');
  perform private.invalidate_team(b,'schedule.manage');
  perform private.invalidate_team(b,'finance.read');
  perform private.invalidate_team(b,'cash.collect');

  return jsonb_build_object('deleted_count',cardinality(target_ids),'deleted_ids',to_jsonb(target_ids));
 when 'staff_delete' then
  owner_emp_id:=private.require_owner(b);
  target_ids:=private.parse_uuid_array(i->'employee_ids','Select at least one staff member to delete');

  -- Lock targeted employee rows in deterministic order
  select count(*) into found_count from (
   select emp.id from public.employees emp
   where emp.id=any(target_ids) and emp.branch_id=b
   order by emp.id for update
  ) locked;
  perform private.must(found_count=cardinality(target_ids),'One or more selected staff members could not be found');

  perform private.must(
   not exists(
    select 1 from public.employees emp
    where emp.id=any(target_ids)
     and (emp.profile_id=auth.uid() or emp.id=owner_emp_id)
   ),
   'You cannot delete your own account'
  );
  perform private.must(
   not exists(
    select 1 from public.employee_roles er
    where er.employee_id=any(target_ids) and er.role_code='owner'
   ),
   'Owner accounts cannot be deleted'
  );

  select coalesce(array_agg(emp.profile_id),array[]::uuid[]) into target_profile_ids
   from public.employees emp
   where emp.id=any(target_ids) and emp.branch_id=b;

  select jsonb_build_object(
   'deleted_count',cardinality(target_ids),
   'employees',coalesce(jsonb_agg(jsonb_build_object(
    'id',emp.id,
    'code',emp.employee_code,
    'name',emp.display_name,
    'roles',coalesce((select jsonb_agg(er.role_code order by er.role_code) from public.employee_roles er where er.employee_id=emp.id),'[]'::jsonb)
   ) order by emp.employee_code,emp.id),'[]'::jsonb)
  ) into summary_meta
  from public.employees emp
  where emp.id=any(target_ids) and emp.branch_id=b;

  -- Preserve historical customer visits & shop revenue; detach former stylist reference
  update public.appointments a
   set employee_id=null,
       snapshot=a.snapshot || jsonb_build_object('former_stylist_name',emp.display_name,'former_stylist_code',emp.employee_code)
   from public.employees emp
   where a.employee_id=emp.id and emp.id=any(target_ids);

  update public.customers set preferred_stylist=null where preferred_stylist=any(target_ids);

  -- Delete non-nullable staff-owned operational rows in FK-safe order
  delete from public.employee_skills where employee_id=any(target_ids);
  delete from public.employee_schedules where employee_id=any(target_ids);
  delete from public.employee_attendance where employee_id=any(target_ids);
  delete from public.leave_requests where employee_id=any(target_ids);
  delete from public.employee_commissions where employee_id=any(target_ids);
  delete from public.salary_records where employee_id=any(target_ids);
  delete from public.employee_roles where employee_id=any(target_ids);
  delete from public.favorite_stylists where employee_id=any(target_ids);

  -- Clean up any orphan customer row tied to the deleted staff member's profile_id
  select coalesce(array_agg(u.id),array[]::uuid[]) into orphan_cust_ids
   from public.customers u where u.profile_id=any(target_profile_ids);
  perform private.purge_customer_rows(orphan_cust_ids);

  delete from public.employees where id=any(target_ids) and branch_id=b;
  perform private.purge_profiles_and_auth(target_profile_ids);

  insert into public.audit_logs(actor,operation,record_id,branch_id)
   values(auth.uid(),'staff_delete',summary_meta::text,b);

  perform private.invalidate('catalog',b);
  perform private.invalidate_team(b,'staff.manage');
  perform private.invalidate_team(b,'schedule.manage');
  perform private.invalidate_team(b,'attendance.manage');
  perform private.invalidate_team(b,'finance.read');

  return jsonb_build_object('deleted_count',cardinality(target_ids),'deleted_ids',to_jsonb(target_ids));
 when 'staff_edit' then
  e:=private.manage_employee(item);
  perform private.must(not exists(select from employee_roles where employee_id=e.id and role_code='owner') or coalesce((i->>'active')::boolean,e.active),'An owner account must remain active');
  perform private.must(coalesce((i->>'active')::boolean,e.active) or not exists(select from appointments where employee_id=e.id and status in ('pending','confirmed','checked_in','in_progress') and ends_at>now()),'Reassign upcoming visits before deactivating this employee');
  update employees set display_name=coalesce(nullif(trim(i->>'name'),''),display_name),designation=coalesce(i->>'designation',designation),
   salary=coalesce((i->>'salary')::numeric,salary),commission_pct=coalesce((i->>'commission_pct')::numeric,commission_pct),
   active=coalesce((i->>'active')::boolean,active),photo_path=coalesce(i->>'photo_path',photo_path) where id=e.id;
  update profiles set full_name=coalesce(nullif(trim(i->>'name'),''),full_name),phone=coalesce(i->>'phone',phone) where id=e.profile_id;
 when 'role_assign' then
  e:=private.manage_employee(item); role_name:=i->>'role';
  perform private.must(role_name<>'owner' and not exists(select from employee_roles where employee_id=e.id and role_code='owner')
   and exists(select from roles where code=role_name and (not privileged or private.allowed('roles.manage',b))),'Role assignment restricted');
  delete from employee_roles where employee_id=e.id; insert into employee_roles values(e.id,role_name);
 when 'permission' then
  perform private.require('roles.manage',b); role_name:=i->>'role';
  perform private.must(role_name not in ('owner','manager') and (i->>'permission') in ('schedule.manage','service.perform','cash.collect','stock.manage','salary.self'),'Restricted permission');
  insert into branch_role_permissions values(b,role_name,i->>'permission',(i->>'enabled')::boolean)
   on conflict(branch_id,role_code,permission) do update set enabled=excluded.enabled;
 when 'schedule' then
  e:=private.manage_employee(eid);
  perform private.must((i->>'weekday')::int between 1 and 7,'Choose a valid weekday');
  perform private.must((i->>'opens')::time<(i->>'closes')::time,'Closing time must be after opening time');
  perform private.must(not exists(
   select 1 from appointments a join branches br on br.id=b
   cross join lateral generate_series(
    ((a.starts_at at time zone br.timezone)::date)::timestamp,
    (((a.ends_at - interval '1 microsecond') at time zone br.timezone)::date)::timestamp,
    interval '1 day'
   ) d(local_day)
   where a.branch_id=b and a.employee_id=eid and a.ends_at>now() and a.status in ('pending','confirmed','checked_in','in_progress')
    and extract(isodow from d.local_day::date)=(i->>'weekday')::int
    and not (
     tstzrange(a.starts_at,a.ends_at,'[)')
     <@ tstzrange((d.local_day::date+(i->>'opens')::time) at time zone br.timezone,(d.local_day::date+(i->>'closes')::time) at time zone br.timezone,'[)')
    )
  ),'Move existing visits before changing this shift');
  delete from employee_schedules where employee_id=eid and weekday=(i->>'weekday')::int;
  insert into employee_schedules(employee_id,weekday,opens,closes) values(eid,(i->>'weekday')::int,(i->>'opens')::time,(i->>'closes')::time);
 when 'schedule_clear' then
  e:=private.manage_employee(eid);
  perform private.must((i->>'weekday')::int between 1 and 7,'Choose a valid weekday');
  perform private.must(not exists(
   select 1 from appointments a join branches br on br.id=b
   join employee_schedules w on w.employee_id=eid and w.weekday=(i->>'weekday')::int
   cross join lateral generate_series(
    ((a.starts_at at time zone br.timezone)::date)::timestamp,
    (((a.ends_at - interval '1 microsecond') at time zone br.timezone)::date)::timestamp,
    interval '1 day'
   ) d(local_day)
   where a.branch_id=b and a.employee_id=eid and a.ends_at>now() and a.status in ('pending','confirmed','checked_in','in_progress')
    and extract(isodow from d.local_day::date)=w.weekday
    and tstzrange(a.starts_at,a.ends_at,'[)')
     && tstzrange((d.local_day::date+w.opens) at time zone br.timezone,(d.local_day::date+w.closes) at time zone br.timezone,'[)')
  ),'Move existing visits before removing this shift');
  delete from employee_schedules where employee_id=eid and weekday=(i->>'weekday')::int;
  perform private.must(found,'No shift configured for this day');
 when 'skill' then perform private.require('staff.manage',b);
  insert into skills(name) values(nullif(trim(i->>'name'),'')) on conflict(name) do update set name=excluded.name returning id into skill;
  e:=private.manage_employee(eid); insert into employee_skills values(eid,skill) on conflict do nothing;
 when 'clock' then
  perform private.must(me is not null,'Employee account required');
  perform 1 from employees where id=me for update;
  if i->>'direction'='in' then insert into employee_attendance(employee_id) values(me);
  elsif i->>'direction'='out' then update employee_attendance set clock_out=now() where employee_id=me and clock_out is null; perform private.must(found,'No open shift');
  else raise exception 'Choose a clock direction'; end if;
 when 'attendance_edit' then perform private.require('attendance.manage',b);
  update employee_attendance set clock_in=(i->>'clock_in')::timestamptz,clock_out=(i->>'clock_out')::timestamptz where id=item and employee_id in(select id from employees where branch_id=b);
  perform private.must(found,'Attendance record unavailable');
 when 'leave' then
  perform private.must(me is not null,'Employee account required');
  insert into leave_requests(employee_id,starts,ends,reason) values(me,(i->>'starts')::date,(i->>'ends')::date,nullif(trim(i->>'reason'),'')) returning id into rec;
  perform private.notify_staff(b,'attendance.manage','Leave request','A team member requested time away.',rec::text);
 when 'leave_decide' then perform private.require('attendance.manage',b);
  select l.* into strict leave_row from leave_requests l join employees emp on emp.id=l.employee_id where l.id=item and emp.branch_id=b and l.status='pending' for update of l,emp;
  perform private.must(i->>'status' in ('approved','declined'),'Choose a leave decision');
  if i->>'status'='approved' then perform private.must(not exists(select from appointments a join branches br on br.id=b where a.employee_id=leave_row.employee_id and a.status in ('pending','confirmed','checked_in','in_progress')
    and (a.starts_at at time zone br.timezone)::date between leave_row.starts and leave_row.ends),'Reassign the booked visits before approving leave'); end if;
  update leave_requests set status=i->>'status' where id=item;
  perform private.notify((select profile_id from employees where id=leave_row.employee_id),'operations','Leave '||(i->>'status'),leave_row.starts||' – '||leave_row.ends,item::text);
 when 'walk_in' then
  perform private.require('schedule.manage',b);
  name_input:=nullif(trim(i->>'name'),'');
  phone_input:=nullif(trim(i->>'phone'),'');
  phone_norm:=private.normalize_phone(phone_input);
  tier_input:=coalesce(nullif(upper(trim(coalesce(i->>'membership_tier',i->>'tier',''))),''),'REGULAR');
  perform private.must(tier_input in ('REGULAR','PREMIUM','ELITE'),'Choose a valid membership tier');
  perform private.must(name_input is not null,'Customer name is required');
  if phone_norm is not null then
   perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_phone|'||phone_norm,0));
   perform private.must(not private.customer_contact_exists(b,phone_input,null,null),'A customer with this phone number already exists');
  else
   phone_input:=null;
  end if;
  insert into customers(branch_id,display_name,phone,membership_tier) values(b,name_input,phone_input,tier_input) returning id into rec;
  insert into loyalty_accounts(customer_id) values(rec);
  return jsonb_build_object('id',rec,'tier',tier_input);
 when 'service' then perform private.require('catalog.manage',b);
  if item is null then insert into services(branch_id,category_id,name,description,price,minutes,discountable,featured,active,minimum_tier)
   values(b,(i->>'category_id')::uuid,nullif(trim(i->>'name'),''),coalesce(i->>'description',''),(i->>'price')::numeric,(i->>'minutes')::int,
   coalesce((i->>'discountable')::boolean,true),coalesce((i->>'featured')::boolean,false),coalesce((i->>'active')::boolean,true),coalesce(i->>'minimum_tier','REGULAR')) returning id into item;
  else update services set name=coalesce(nullif(trim(i->>'name'),''),name),category_id=coalesce((i->>'category_id')::uuid,category_id),
   description=coalesce(i->>'description',description),price=coalesce((i->>'price')::numeric,price),minutes=coalesce((i->>'minutes')::int,minutes),
   active=coalesce((i->>'active')::boolean,active),discountable=coalesce((i->>'discountable')::boolean,discountable),featured=coalesce((i->>'featured')::boolean,featured),
   minimum_tier=coalesce(i->>'minimum_tier',minimum_tier),photo_path=coalesce(i->>'photo_path',photo_path) where id=item and branch_id=b; perform private.must(found,'Service unavailable');
  end if;
  if i ? 'skills' then delete from service_skills where service_id=item;
   insert into service_skills select item,value::uuid from jsonb_array_elements_text(i->'skills'); end if;
 when 'plan' then perform private.require('plans.manage',b);
  insert into membership_plans(branch_id,tier,months,price,active) values(b,i->>'tier',(i->>'months')::int,(i->>'price')::numeric,coalesce((i->>'active')::boolean,true))
   on conflict(branch_id,tier,months) do update set price=excluded.price,active=excluded.active;
 when 'benefits' then perform private.require('plans.manage',b);
  perform private.must(i->>'complimentary_service' is null or exists(select from services where id=(i->>'complimentary_service')::uuid and branch_id=b),'Unknown complimentary service');
  update membership_benefits set description=i->>'description',discount_pct=(i->>'discount_pct')::numeric,points_per_unit=(i->>'points_per_unit')::numeric,
   priority_days=(i->>'priority_days')::int,complimentary_service=(i->>'complimentary_service')::uuid,complimentary_count=coalesce((i->>'complimentary_count')::int,0)
   where branch_id=b and tier=i->>'tier'; perform private.must(found,'Unknown membership');
 when 'promotion' then perform private.require('plans.manage',b);
  insert into promo_codes(branch_id,code,description,discount_pct,starts_at,ends_at,max_uses,tier,active)
   values(b,upper(trim(i->>'code')),i->>'description',(i->>'discount_pct')::numeric,(i->>'starts_at')::timestamptz,(i->>'ends_at')::timestamptz,(i->>'max_uses')::int,i->>'tier',coalesce((i->>'active')::boolean,true))
   on conflict(branch_id,code) do update set description=excluded.description,discount_pct=excluded.discount_pct,starts_at=excluded.starts_at,ends_at=excluded.ends_at,
   max_uses=excluded.max_uses,tier=excluded.tier,active=excluded.active returning id into rec;
  if coalesce((i->>'announce')::boolean,false) then perform private.notify(u.profile_id,'offers','New salon offer',i->>'description',rec::text||(i->>'code')) from customers u where u.branch_id=b; end if;
 when 'supplier' then perform private.require('stock.manage',b);
  insert into suppliers(branch_id,name,contact) values(b,nullif(trim(i->>'name'),''),i->>'contact') on conflict(branch_id,name) do update set contact=excluded.contact;
 when 'product' then perform private.require('stock.manage',b);
  perform private.must(i->>'supplier_id' is null or exists(select from suppliers where id=(i->>'supplier_id')::uuid and branch_id=b),'Unknown supplier');
  insert into products(branch_id,sku,name,category,purchase_price,selling_price,minimum,supplier_id,expires) values(b,upper(trim(i->>'sku')),nullif(trim(i->>'name'),''),
   i->>'category',(i->>'purchase_price')::numeric,(i->>'selling_price')::numeric,(i->>'minimum')::numeric,(i->>'supplier_id')::uuid,(i->>'expires')::date)
   on conflict(branch_id,sku) do update set name=excluded.name,category=excluded.category,purchase_price=excluded.purchase_price,
   selling_price=excluded.selling_price,minimum=excluded.minimum,supplier_id=excluded.supplier_id,expires=excluded.expires;
 when 'stock' then perform private.require('stock.manage',b);
  select * into strict p from products where id=item and branch_id=b for update; val:=(i->>'delta')::numeric;
  perform private.must((i->>'kind'='purchase' and val>0) or (i->>'kind'='usage' and val<0) or i->>'kind'='adjustment','Check the movement direction');
  update products set quantity=quantity+val where id=item;
  insert into inventory_movements(product_id,kind,delta,unit_cost,note,actor) values(item,i->>'kind',val,p.purchase_price,coalesce(i->>'note',''),auth.uid()) returning id into rec;
  if p.quantity+val<=p.minimum then perform private.notify_staff(b,'stock.manage','Low stock',p.name,rec::text); end if;
 when 'expense' then perform private.require('finance.write',b);
  insert into expenses(branch_id,label,amount,spent_on) values(b,nullif(trim(i->>'label'),''),(i->>'amount')::numeric,(i->>'date')::date);
 when 'salary' then perform private.require('finance.write',b);
  perform private.must(exists(select from employees where id=eid and branch_id=b),'Unknown employee');
  insert into salary_records(employee_id,amount,period) values(eid,(i->>'amount')::numeric,date_trunc('month',(i->>'period')::date)::date);
 when 'support_reply' then perform private.require('crm.manage',b);
  update support_tickets set response=nullif(trim(i->>'response'),'') where id=item and customer_id in(select id from customers where branch_id=b)
   returning customer_id into strict c;
  perform private.notify((select profile_id from customers where id=c),'operations','Reply from the salon',i->>'response',item||md5(i->>'response'));
 when 'reward_config' then perform private.require('plans.manage',b);
  insert into rewards(branch_id,name,points,active) values(b,nullif(trim(i->>'name'),''),(i->>'points')::int,(i->>'active')::boolean)
   on conflict(branch_id,name) do update set points=excluded.points,active=excluded.active;
 when 'reward_redeem' then
  c:=private.customer();
  perform 1 from loyalty_accounts where customer_id=c for update;
  insert into reward_vouchers(reward_id,customer_id,name,points)
   select r.id,c,r.name,r.points from rewards r join loyalty_accounts l on l.customer_id=c where r.active and r.id=item and r.branch_id=b and l.points>=r.points returning id,points into rec,val;
  perform private.must(found,'Insufficient points or reward unavailable');
  perform private.points(c,-val::int,'Reward redemption','reward-'||rec);
 when 'reward_collect' then perform private.require('cash.collect',b);
  update reward_vouchers set used=true where code=(i->>'code')::uuid and not used and exists(select from rewards r where r.id=reward_id and r.branch_id=b);
  perform private.must(found,'Voucher unavailable or already collected');
 when 'rewards_config' then perform private.require('plans.manage',b);
  update branches set referral_points=(i->>'referral_points')::int,birthday_points=(i->>'birthday_points')::int where id=b;
 else raise exception 'Unknown operation';
 end case;
 return jsonb_build_object('id',coalesce(rec,item,eid));
end $$;

revoke execute on function private.operations(text,jsonb) from public,anon,authenticated;
