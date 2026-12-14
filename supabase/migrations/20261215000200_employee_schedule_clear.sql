-- 20261215000200_employee_schedule_clear.sql:
-- Add explicit weekday shift removal (schedule_clear) for Team Directory schedule management
-- while preserving branch isolation, staff.manage permissions, and upcoming-appointment protection.
-- Does not seed default schedules or alter existing explicit schedule requirements.

create or replace function private.operations(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); me uuid:=private.employee(); eid uuid:=(i->>'employee_id')::uuid; item uuid:=(i->>'id')::uuid;
 p products; e employees; svc services; leave_row leave_requests; role_name text; val numeric; rec uuid; c uuid; skill uuid;
 phone_input text; phone_norm text; email_input text; name_input text; bday date;
begin
 case action
 when 'customer_create' then
  perform private.require('crm.manage',b);
  name_input:=nullif(trim(i->>'name'),'');
  phone_input:=nullif(trim(i->>'phone'),'');
  phone_norm:=private.normalize_phone(phone_input);
  email_input:=nullif(lower(trim(i->>'email')),'');
  bday:=nullif(trim(i->>'birthday'),'')::date;
  perform private.must(name_input is not null and phone_norm is not null,'Customer name and phone number are required');
  perform private.must(bday is null or bday<=current_date,'Check date of birth');
  perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_phone|'||phone_norm,0));
  if email_input is not null then perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_email|'||email_input,0)); end if;
  perform private.must(not private.customer_contact_exists(b,phone_input,email_input,null),'A customer with this phone number or email already exists');
  insert into customers(branch_id,display_name,phone,email,birthday,billing_address,billing_city,preferences,photo_path)
   values(b,name_input,phone_input,email_input,bday,nullif(trim(i->>'billing_address'),''),nullif(trim(i->>'billing_city'),''),coalesce(trim(i->>'preferences'),''),nullif(trim(i->>'photo_path'),''))
   returning id into rec;
  insert into loyalty_accounts(customer_id) values(rec);
 when 'customer_edit' then
  perform private.require('crm.manage',b);
  c:=(i->>'id')::uuid;
  perform private.must(exists(select from customers where id=c and branch_id=b),'Customer unavailable');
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
  update customers set
   display_name=coalesce(nullif(trim(i->>'name'),''),display_name),
   phone=case when i?'phone' then case when phone_norm is not null then phone_input else null end else phone end,
   email=case when i?'email' then email_input else email end,
   birthday=case when i?'birthday' then bday else birthday end,
   billing_address=case when i?'billing_address' then nullif(trim(i->>'billing_address'),'') else billing_address end,
   billing_city=case when i?'billing_city' then nullif(trim(i->>'billing_city'),'') else billing_city end,
   preferences=case when i?'preferences' then coalesce(trim(i->>'preferences'),'') else preferences end,
   photo_path=case when i?'photo_path' then nullif(trim(i->>'photo_path'),'') else photo_path end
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
 when 'schedule_clear' then
  e:=private.manage_employee(eid);
  perform private.must((i->>'weekday')::int between 1 and 7,'Choose a valid weekday');
  perform private.must(not exists(select from appointments a join branches br on br.id=b where a.employee_id=eid and a.starts_at>now() and a.status not in ('cancelled','no_show')
   and extract(isodow from a.starts_at at time zone br.timezone)=(i->>'weekday')::int),'Move existing visits before removing this shift');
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
  perform private.must(name_input is not null,'Customer name is required');
  if phone_norm is not null then
   perform pg_advisory_xact_lock(hashtextextended(b::text||'|customer_phone|'||phone_norm,0));
   perform private.must(not private.customer_contact_exists(b,phone_input,null,null),'A customer with this phone number already exists');
  else
   phone_input:=null;
  end if;
  insert into customers(branch_id,display_name,phone) values(b,name_input,phone_input) returning id into rec;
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

-- Ensure employee schedule edits/removals invalidate Team Directory and catalog across branch devices
create or replace function private.change_event() returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare row_data jsonb:=case when tg_op='DELETE' then to_jsonb(old) else to_jsonb(new) end;
 b uuid:=(row_data->>'branch_id')::uuid; c uuid:=(row_data->>'customer_id')::uuid; emp uuid:=(row_data->>'employee_id')::uuid;
begin
 if c is not null then
  perform private.invalidate('account',u.profile_id) from customers u where u.id=c;
  if b is null then select branch_id into b from customers where id=c; end if;
 end if;
 if emp is not null then
  perform private.invalidate('account',e.profile_id) from employees e where e.id=emp;
  if b is null then select branch_id into b from employees where id=emp; end if;
 end if;
 case
 when tg_table_name in ('services','promo_codes','membership_plans','membership_benefits','rewards') then perform private.invalidate('catalog',b);
 when tg_table_name='customers' then
  perform private.invalidate('account',(row_data->>'profile_id')::uuid);
  perform private.invalidate_team(b,'crm.manage');
  perform private.invalidate_team(b,'schedule.manage');
 when tg_table_name='employee_schedules' then
  perform private.invalidate_team(b,'staff.manage');
  perform private.invalidate('catalog',b);
 when tg_table_name='appointments' then
  if tg_op='UPDATE' and old.employee_id<>new.employee_id then perform private.invalidate('account',profile_id) from employees where id=old.employee_id; end if;
  perform private.invalidate_team(b,'schedule.manage');perform private.invalidate_team(b,'finance.read');
 when tg_table_name='payments' then perform private.invalidate_team(b,'cash.collect');perform private.invalidate_team(b,'finance.read');
 when tg_table_name='products' then perform private.invalidate_team(b,'stock.manage');
 when tg_table_name='employees' then perform private.invalidate('account',(row_data->>'profile_id')::uuid);
  if tg_op<>'UPDATE' or (to_jsonb(old)-array['salary','commission_pct','updated_at']) is distinct from (row_data-array['salary','commission_pct','updated_at']) then perform private.invalidate('catalog',b); end if;
 when tg_table_name in ('profiles','notifications') then perform private.invalidate('account',coalesce((row_data->>'profile_id')::uuid,(row_data->>'id')::uuid));
 when tg_table_name='support_tickets' then perform private.invalidate_team(b,'crm.manage');
 when tg_table_name='branch_role_permissions' then
  perform private.invalidate('account',e.profile_id) from employees e join employee_roles er on er.employee_id=e.id
   where e.branch_id=b and er.role_code=row_data->>'role_code' order by e.id;
 else null;
 end case;
 return null;
end $$;
