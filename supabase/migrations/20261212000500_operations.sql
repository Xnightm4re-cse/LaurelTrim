create function private.manage_employee(eid uuid) returns employees language plpgsql set search_path=public,pg_temp as $$
declare e employees;
begin
 perform private.require('staff.manage',private.branch());
 select * into strict e from employees where id=eid and branch_id=private.branch() for update;
 perform private.must(not exists(select from employee_roles er join roles r on r.code=er.role_code where er.employee_id=eid and r.privileged)
 or private.allowed('roles.manage',e.branch_id),'Only an owner can manage this account');
 return e;
end $$;
create function private.operations(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare b uuid:=private.branch(); me uuid:=private.employee(); eid uuid:=(i->>'employee_id')::uuid; item uuid:=(i->>'id')::uuid;
 p products; e employees; svc services; leave_row leave_requests; role_name text; val numeric; rec uuid; c uuid; skill uuid;
begin
 case action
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
  insert into customers(branch_id,display_name) values(b,nullif(trim(i->>'name'),'')) returning id into rec;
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

create function private.account(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare c uuid:=private.customer(); b uuid:=private.branch(); item uuid:=(i->>'id')::uuid; who uuid:=auth.uid();
begin
 case action
 when 'profile' then
  perform private.must(c is not null,'Customer account required');
  perform private.must(i->>'preferred_stylist' is null or exists(select from employees where id=(i->>'preferred_stylist')::uuid and branch_id=b and active),'Unknown stylist');
  perform private.must(i->>'birthday' is null or (i->>'birthday')::date<=current_date,'Check your date of birth');
  update profiles set full_name=coalesce(nullif(trim(i->>'full_name'),''),full_name),phone=coalesce(i->>'phone',phone),
   photo_path=coalesce(i->>'photo_path',photo_path) where id=who;
  update customers set display_name=(select full_name from profiles where id=who),birthday=case when i?'birthday' then (i->>'birthday')::date else birthday end,
   billing_address=coalesce(i->>'billing_address',billing_address),billing_city=coalesce(i->>'billing_city',billing_city),billing_country=coalesce(i->>'billing_country',billing_country),
   preferences=coalesce(i->>'preferences',preferences),gender=coalesce(i->>'gender',gender),
   preferred_stylist=case when i?'preferred_stylist' then (i->>'preferred_stylist')::uuid else preferred_stylist end where id=c;
 when 'favorite_service' then
  perform private.must(exists(select from services where id=item and branch_id=b and active),'Unknown service');
  if (i->>'enabled')::boolean then insert into favorite_services values(c,item) on conflict do nothing; else delete from favorite_services where customer_id=c and service_id=item; end if;
 when 'favorite_stylist' then
  perform private.must(exists(select from employees where id=item and branch_id=b and active),'Unknown stylist');
  if (i->>'enabled')::boolean then insert into favorite_stylists values(c,item) on conflict do nothing; else delete from favorite_stylists where customer_id=c and employee_id=item; end if;
 when 'referral' then
  update customers set referred_by=(select id from customers where referral_code=upper(trim(i->>'code')) and branch_id=b and id<>c)
   where id=c and referred_by is null and not exists(select from payments where customer_id=c and paid_at is not null);
  perform private.must(found and (select referred_by is not null from customers where id=c),'Referral unavailable');
 when 'review' then
  perform private.must(exists(select from appointments where id=item and customer_id=c and status='completed'),'Review a completed visit');
  insert into reviews(appointment_id,customer_id,rating,comment) values(item,c,(i->>'rating')::int,coalesce(i->>'comment',''))
   on conflict(appointment_id) do update set rating=excluded.rating,comment=excluded.comment;
 when 'support' then insert into support_tickets(customer_id,message) values(c,nullif(trim(i->>'message'),''));
 when 'notification_read' then update notifications set read_at=now() where id=item and profile_id=who;
 when 'preferences' then update notification_preferences set bookings=(i->>'bookings')::boolean,membership=(i->>'membership')::boolean,
  offers=(i->>'offers')::boolean,operations=(i->>'operations')::boolean,rewards=(i->>'rewards')::boolean where profile_id=who;
 else raise exception 'Unknown account action';
 end case; return '{}'::jsonb;
end $$;

create function public.salon_command(action text,input jsonb,request_id uuid) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare saved private.commands; result jsonb; who uuid:=auth.uid();
begin
 perform private.must(who is not null and private.branch() is not null,'Active account required');
 perform private.must(request_id is not null and jsonb_typeof(input)='object' and octet_length(input::text)<=16000,'Invalid request');
 perform pg_advisory_xact_lock(hashtextextended(who::text||request_id::text,0));
 select cmd.* into saved from private.commands cmd where cmd.actor=who and cmd.request_id=salon_command.request_id;
 if found then perform private.must(saved.action=action and saved.input=input,'Request key already used'); return saved.result; end if;
 if action in ('book','reschedule','visit_status','visit_note','acknowledge') then result:=private.change_booking(action,input);
 elsif action in ('cash','refund','gift_redeem','gift_buy','plan_buy','plan_cancel','plan_renewal') then result:=private.money(action,input);
 elsif action in ('profile','favorite_service','favorite_stylist','referral','review','support','notification_read','preferences') then result:=private.account(action,input);
 else result:=private.operations(action,input); end if;
 insert into private.commands values(who,request_id,action,input,result,now());
 return result;
end $$;

revoke execute on function
 private.manage_employee(uuid),
 private.operations(text,jsonb),
 private.account(text,jsonb),
 public.salon_command(text,jsonb,uuid)
 from public,anon,authenticated;
