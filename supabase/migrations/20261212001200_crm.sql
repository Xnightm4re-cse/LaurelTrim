-- 20261212001200_crm.sql: Enhance customer CRM schema, photo access, and operational RPCs
alter table public.customers add column if not exists phone text;
alter table public.customers add column if not exists email text;
alter table public.customers add column if not exists photo_path text;

create or replace function private.image_access(path text,writing boolean) returns boolean language plpgsql stable security definer set search_path=public,pg_temp as $$
declare parts text[]:=string_to_array(path,'/');
begin
 if cardinality(parts)<>3 or parts[3]!~'^[a-zA-Z0-9._-]+$' then return false; end if;
 if parts[1]='profile' then return parts[2]=auth.uid()::text; end if;
 if parts[2] is distinct from private.branch()::text then return false; end if;
 if parts[1]='service' then return not writing or private.allowed('catalog.manage',private.branch()); end if;
 if parts[1]='team' then return not writing or private.allowed('staff.manage',private.branch()); end if;
 if parts[1]='customer' then return not writing or private.allowed('crm.manage',private.branch()) or private.allowed('schedule.manage',private.branch()); end if;
 return false;
end $$;

create or replace function private.operations(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); me uuid:=private.employee(); eid uuid:=(i->>'employee_id')::uuid; item uuid:=(i->>'id')::uuid;
 p products; e employees; svc services; leave_row leave_requests; role_name text; val numeric; rec uuid; c uuid; skill uuid;
 phone_input text; email_input text; name_input text;
begin
 case action
 when 'customer_create' then
  perform private.require('crm.manage',b);
  name_input:=nullif(trim(i->>'name'),'');
  phone_input:=nullif(trim(i->>'phone'),'');
  email_input:=nullif(lower(trim(i->>'email')),'');
  perform private.must(name_input is not null and phone_input is not null, 'Customer name and phone number are required');
  perform private.must(not exists(select from customers where branch_id=b and (phone=phone_input or (email_input is not null and email=email_input))), 'A customer with this phone number or email already exists');
  insert into customers(branch_id,display_name,phone,email,birthday,billing_address,billing_city,preferences,photo_path)
   values(b,name_input,phone_input,email_input,(i->>'birthday')::date,i->>'billing_address',i->>'billing_city',coalesce(i->>'preferences',''),i->>'photo_path')
   returning id into rec;
  insert into loyalty_accounts(customer_id) values(rec);
 when 'customer_edit' then
  perform private.require('crm.manage',b);
  c:=(i->>'id')::uuid;
  perform private.must(exists(select from customers where id=c and branch_id=b), 'Customer unavailable');
  phone_input:=nullif(trim(i->>'phone'),'');
  email_input:=nullif(lower(trim(i->>'email')),'');
  if phone_input is not null then
   perform private.must(not exists(select from customers where branch_id=b and id<>c and phone=phone_input), 'Another customer has this phone number');
  end if;
  if email_input is not null then
   perform private.must(not exists(select from customers where branch_id=b and id<>c and email=email_input), 'Another customer has this email address');
  end if;
  update customers set display_name=coalesce(nullif(trim(i->>'name'),''),display_name),
   phone=coalesce(phone_input,phone),
   email=coalesce(email_input,email),
   birthday=case when i?'birthday' then (i->>'birthday')::date else birthday end,
   billing_address=coalesce(i->>'billing_address',billing_address),
   billing_city=coalesce(i->>'billing_city',billing_city),
   preferences=coalesce(i->>'preferences',preferences),
   photo_path=coalesce(i->>'photo_path',photo_path)
   where id=c and branch_id=b;
  rec:=c;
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
  perform private.must(not exists(select from appointments a join branches br on br.id=b where a.employee_id=eid and a.starts_at>now() and a.status not in ('cancelled','no_show')
   and extract(isodow from a.starts_at at time zone br.timezone)=(i->>'weekday')::int
   and ((a.starts_at at time zone br.timezone)::time<(i->>'opens')::time or (a.ends_at at time zone br.timezone)::time>(i->>'closes')::time)),'Move existing visits before changing this shift');
  delete from employee_schedules where employee_id=eid and weekday=(i->>'weekday')::int;
  insert into employee_schedules(employee_id,weekday,opens,closes) values(eid,(i->>'weekday')::int,(i->>'opens')::time,(i->>'closes')::time);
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
  insert into leave_requests(employee_id,starts,ends,reason) values(me,(i->>'starts')::date,(i->>'ends')::date,nullif(trim(i->>'reason'),'')) returning id into rec;
  perform private.notify_staff(b,'attendance.manage','Leave request','A team member requested time away.',rec::text);
 when 'leave_decide' then perform private.require('attendance.manage',b);
  select l.* into strict leave_row from leave_requests l join employees emp on emp.id=l.employee_id where l.id=item and emp.branch_id=b and l.status='pending' for update of l,emp;
  perform private.must(i->>'status' in ('approved','declined'),'Choose a leave decision');
  if i->>'status'='approved' then perform private.must(not exists(select from appointments a join branches br on br.id=b where a.employee_id=leave_row.employee_id and a.status in ('pending','confirmed','checked_in','in_progress')
    and (a.starts_at at time zone br.timezone)::date between leave_row.starts and leave_row.ends),'Reassign the booked visits before approving leave'); end if;
  update leave_requests set status=i->>'status' where id=item;
  perform private.notify((select profile_id from employees where id=leave_row.employee_id),'operations','Leave '||(i->>'status'),leave_row.starts||' – '||leave_row.ends,item::text);
 when 'walk_in' then perform private.require('schedule.manage',b);
  insert into customers(branch_id,display_name,phone) values(b,nullif(trim(i->>'name'),''),i->>'phone') returning id into rec;
  insert into loyalty_accounts(customer_id) values(rec);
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

create or replace function public.salon_view(section text,input jsonb default '{}') returns jsonb language plpgsql stable security definer set search_path=public,pg_temp as $$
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
  return jsonb_build_object('customers',(select coalesce(jsonb_agg(to_jsonb(rows_)),'[]'::jsonb) from (select u.id,u.display_name,u.created_at,
   coalesce(u.photo_path, pr.photo_path) as photo_path,
   u.birthday,u.billing_address,u.billing_city,
   case when private.allowed('crm.manage',b) then coalesce(u.phone, pr.phone) end as phone,
   case when private.allowed('crm.manage',b) then coalesce(u.email, pr.email) end as email,
   case when private.allowed('crm.manage',b) then u.preferences end as preferences,
   private.terms(u.id)->>'tier' as tier,
   case when private.allowed('crm.manage',b) then l.points end as points,
   (select max(a.starts_at) from appointments a where a.customer_id=u.id and a.status='completed') as last_visit,
   (select coalesce(sum(a.total),0) from appointments a where a.customer_id=u.id and a.status='completed') as total_spending,
   (select count(*) from appointments a where a.customer_id=u.id and a.status='completed') as total_visits
   from customers u left join profiles pr on pr.id=u.profile_id left join loyalty_accounts l on l.customer_id=u.id where u.branch_id=b
   and (u.display_name ilike '%'||srch||'%' or u.id::text=srch or u.card_number::text=srch or (private.allowed('crm.manage',b) and (coalesce(u.phone, pr.phone)=srch or lower(coalesce(u.email, pr.email))=lower(srch))))
   and (input->>'tier' is null or input->>'tier'='' or private.terms(u.id)->>'tier'=input->>'tier')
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
