-- Runs inside a single transaction on the local Supabase test database.
begin;
create extension if not exists pgtap with schema extensions;
set local search_path=public,extensions,pg_temp;
select no_plan();

create temporary table fixture_keys(key text primary key,val text);
grant all on fixture_keys to authenticated;
create function pg_temp.v(k text) returns text language sql stable as $$ select val from pg_temp.fixture_keys where key=k $$;
create function pg_temp.actor(k text) returns void language plpgsql as $$
begin
 perform set_config('request.jwt.claim.sub',pg_temp.v(k),true);
 perform set_config('request.jwt.claims',jsonb_build_object('sub',pg_temp.v(k),'role','authenticated')::text,true);
end $$;
create function pg_temp.rejected(statement text) returns boolean language plpgsql as $$
begin execute statement; return false;
exception when insufficient_privilege or raise_exception or exclusion_violation or unique_violation or check_violation or no_data_found then return true;
end $$;
insert into fixture_keys select n,gen_random_uuid()::text from unnest(array['alice','bob','owner','stylist','branch','service','plan','product','request','cash_key','stock_key']) n;
insert into auth.users(id,email,raw_user_meta_data,raw_app_meta_data)
 select val::uuid,val||'@fixture.invalid',jsonb_build_object('full_name',key),jsonb_build_object('salon_staff',key in ('owner','stylist')) from fixture_keys where key in ('alice','bob','owner','stylist');
insert into branches(id,slug,name,timezone) values(pg_temp.v('branch')::uuid,pg_temp.v('branch'),'Integration branch','UTC');
insert into membership_benefits(branch_id,tier,discount_pct,points_per_unit) select pg_temp.v('branch')::uuid,code,case code when 'PREMIUM' then 10 else 0 end,0.1 from memberships;
update profiles set phone='+8801700000000' where id=pg_temp.v('alice')::uuid;
update customers set billing_address='Test billing address',billing_city='Test city',billing_country='Bangladesh',branch_id=pg_temp.v('branch')::uuid where profile_id in(pg_temp.v('alice')::uuid,pg_temp.v('bob')::uuid);
insert into employees(profile_id,branch_id,display_name,designation,commission_pct) select val::uuid,pg_temp.v('branch')::uuid,key,key,15 from fixture_keys where key in ('owner','stylist');
insert into employee_roles select e.id,case when e.profile_id=pg_temp.v('owner')::uuid then 'owner' else 'senior_stylist' end from employees e where e.branch_id=pg_temp.v('branch')::uuid;
insert into fixture_keys select 'stylist_id',id::text from employees where profile_id=pg_temp.v('stylist')::uuid;
insert into employee_schedules(employee_id,weekday,opens,closes) select pg_temp.v('stylist_id')::uuid,n,'09:00','17:00' from generate_series(1,7) n;
insert into services(id,branch_id,category_id,name,price,minutes) values(pg_temp.v('service')::uuid,pg_temp.v('branch')::uuid,(select id from service_categories limit 1),'Test cut',1000,45);
insert into membership_plans(id,branch_id,tier,months,price) values(pg_temp.v('plan')::uuid,pg_temp.v('branch')::uuid,'PREMIUM',1,500);
insert into promo_codes(branch_id,code,discount_pct,starts_at,ends_at) values(pg_temp.v('branch')::uuid,'TEST',20,now()-interval '1 day',now()+interval '3 days');
insert into products(id,branch_id,sku,name,purchase_price,selling_price,minimum) values(pg_temp.v('product')::uuid,pg_temp.v('branch')::uuid,'TEST','Test product',10,20,2);
insert into fixture_keys values('date',((now() at time zone 'UTC')::date+1)::text);
create function pg_temp.booking() returns jsonb language sql stable as $$ select jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date'),
 'starts_at',pg_temp.v('slot'),'promo','TEST','expected_total',720) $$;

set local role authenticated;
select pg_temp.actor('alice');
select is(salon_view('identity')->'terms'->>'tier','REGULAR','Registration starts with Regular access');
select ok(not has_function_privilege('authenticated','public.gateway_verified(text,numeric,text,text,text)','EXECUTE'),'Verification is restricted to the server worker');
select ok(not has_table_privilege('authenticated','public.payments','INSERT'),'Client cannot post a payment directly');
select is((select count(*) from profiles),1::bigint,'RLS only returns the customer’s own profile');
select ok(pg_temp.rejected($q$select salon_view('report')$q$),'Customer cannot read business finances');
insert into fixture_keys values('membership_invoice',salon_command('plan_buy',jsonb_build_object('plan_id',pg_temp.v('plan')),gen_random_uuid())->>'id');
select is(salon_view('identity')->'terms'->>'tier','REGULAR','Pending purchase does not activate benefits');
select pg_temp.actor('owner');
select salon_command('cash',jsonb_build_object('id',pg_temp.v('membership_invoice')),gen_random_uuid());
select pg_temp.actor('alice');
select is(salon_view('identity')->'terms'->>'tier','PREMIUM','Collected purchase activates the purchased tier');
insert into fixture_keys values('slot',available_slots(jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date')))->0->>'starts_at');
select is((booking_quote(pg_temp.booking())->>'total')::numeric,720::numeric,'Membership and code discounts are calculated sequentially');
insert into fixture_keys values('visit',salon_command('book',pg_temp.booking(),pg_temp.v('request')::uuid)->>'id');
select is(salon_command('book',pg_temp.booking(),pg_temp.v('request')::uuid)->>'id',pg_temp.v('visit'),'Retry returns the same reservation');
select ok(pg_temp.rejected($q$select salon_command('book',pg_temp.booking()||'{"expected_total":0}',pg_temp.v('request')::uuid)$q$),'Request key binds to its original input');
select ok(not exists(select from jsonb_array_elements(available_slots(jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date')))) v where v->>'starts_at'=pg_temp.v('slot')),'Occupied time disappears');
select pg_temp.actor('bob');
select is(jsonb_array_length(salon_view('visits')->'visits'),0,'A second customer cannot read the first booking');
select ok(pg_temp.rejected($q$select salon_command('book',pg_temp.booking()||'{"expected_total":800}',gen_random_uuid())$q$),'Another customer cannot reserve overlapping time');
select pg_temp.actor('alice');
insert into fixture_keys values('move_slot',available_slots(jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date'),'appointment_id',pg_temp.v('visit')))->1->>'starts_at');
select salon_command('reschedule',jsonb_build_object('id',pg_temp.v('visit'),'starts_at',pg_temp.v('move_slot')),gen_random_uuid());
select is((select starts_at from appointments where id=pg_temp.v('visit')::uuid),pg_temp.v('move_slot')::timestamptz,'Reschedule replaces the reservation');
insert into fixture_keys values('later',available_slots(jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date')))->-1->>'starts_at');
insert into fixture_keys values('cancel_visit',salon_command('book',pg_temp.booking()||jsonb_build_object('starts_at',pg_temp.v('later')),gen_random_uuid())->>'id');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('cancel_visit'),'status','cancelled'),gen_random_uuid());
select is((select status from appointments where id=pg_temp.v('cancel_visit')::uuid),'cancelled','Customer cancellation is recorded');
reset role;
-- Bring the appointment to today to exercise the same-day check-in rule.
update appointments set starts_at=starts_at-interval '1 day',ends_at=ends_at-interval '1 day' where id=pg_temp.v('visit')::uuid;
set local role authenticated;
select pg_temp.actor('stylist');
select ok(pg_temp.rejected($q$select salon_view('team')$q$),'Stylist cannot read coworker payroll');
select ok(pg_temp.rejected($q$select salon_view('report')$q$),'Stylist cannot read owner reports');
select salon_command('clock','{"direction":"in"}',gen_random_uuid());
select ok((salon_view('shift')->>'clocked_in')::boolean,'Employee can clock in');
select ok(pg_temp.rejected($q$select salon_command('clock','{"direction":"in"}',gen_random_uuid())$q$),'Duplicate open shift is rejected');
select salon_command('clock','{"direction":"out"}',gen_random_uuid());
select ok(not (salon_view('shift')->>'clocked_in')::boolean,'Employee can clock out');
select pg_temp.actor('owner');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit'),'status','checked_in'),gen_random_uuid());
select pg_temp.actor('stylist');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit'),'status','in_progress'),gen_random_uuid());
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit'),'status','completed'),gen_random_uuid());
select pg_temp.actor('alice');
insert into fixture_keys select 'invoice',id::text from payments where appointment_id=pg_temp.v('visit')::uuid;
select is((select status from payments where id=pg_temp.v('invoice')::uuid),'pending','Completion issues an unpaid invoice');
insert into fixture_keys values('tx',gateway_begin(pg_temp.v('invoice')::uuid,'bkash')->>'transaction');
reset role;
select ok(pg_temp.rejected($q$select gateway_verified(pg_temp.v('tx'),719,'BDT','test-validation','test-bank')$q$),'Database independently verifies the collected amount');
select gateway_verified(pg_temp.v('tx'),720,'BDT','test-validation','test-bank');
select gateway_verified(pg_temp.v('tx'),720,'BDT','test-validation','test-bank');
select is((select sum(amount) from employee_commissions where payment_id=pg_temp.v('invoice')::uuid),108::numeric,'Repeated verification posts commission once');
select is((select points from loyalty_accounts where customer_id=(select id from customers where profile_id=pg_temp.v('alice')::uuid)),72,'Loyalty uses the booking terms');
select private.refund(pg_temp.v('invoice')::uuid,120,'Test refund','test-refund');
select private.refund(pg_temp.v('invoice')::uuid,120,'Test refund','test-refund');
select is((select sum(amount) from employee_commissions where payment_id=pg_temp.v('invoice')::uuid),90::numeric,'Partial refund reverses the proportional commission once');
set local role authenticated;
select pg_temp.actor('owner');
select salon_command('stock',jsonb_build_object('id',pg_temp.v('product'),'kind','purchase','delta',5),pg_temp.v('stock_key')::uuid);
select salon_command('stock',jsonb_build_object('id',pg_temp.v('product'),'kind','purchase','delta',5),pg_temp.v('stock_key')::uuid);
select is((select quantity from products where id=pg_temp.v('product')::uuid),5::numeric,'Repeated stock movement posts once');
select ok(pg_temp.rejected($q$select salon_command('stock',jsonb_build_object('id',pg_temp.v('product'),'kind','usage','delta',-6),gen_random_uuid())$q$),'Overdrawn inventory is rejected');
select salon_command('stock',jsonb_build_object('id',pg_temp.v('product'),'kind','usage','delta',-3),gen_random_uuid());
select is((salon_view('report')->>'revenue')::numeric,1100::numeric,'Revenue includes collected membership and net service receipts');
select is((salon_view('report')->>'profit')::numeric,980::numeric,'Profit deducts commission and consumed supplies');
select ok(jsonb_array_length(salon_view('inbox')->'notifications')>0,'Financial and stock events create notifications');
select pg_temp.actor('alice');
select salon_command('review',jsonb_build_object('id',pg_temp.v('visit'),'rating',5,'comment','Integration test'),gen_random_uuid());
select is((salon_view('inbox')->'reviews'->0->>'rating')::int,5,'Customer can review a completed visit');
select pg_temp.actor('owner');
select salon_command('reward_config','{"name":"Desk reward","points":20,"active":true}',gen_random_uuid());
select pg_temp.actor('alice');
insert into fixture_keys values('reward',salon_view('wallet')->'rewards'->0->>'id');
select salon_command('reward_redeem',jsonb_build_object('id',pg_temp.v('reward')),gen_random_uuid());
select is((salon_view('identity')->>'points')::int,40,'Reward redemption debits the remaining loyalty points');
insert into fixture_keys values('voucher',salon_view('wallet')->'vouchers'->0->>'code');
select pg_temp.actor('owner');
select salon_command('reward_collect',jsonb_build_object('code',pg_temp.v('voucher')),gen_random_uuid());
select ok(pg_temp.rejected($q$select salon_command('reward_collect',jsonb_build_object('code',pg_temp.v('voucher')),gen_random_uuid())$q$),'Collected voucher cannot be redeemed twice');
select pg_temp.actor('alice');
insert into fixture_keys values('gift_invoice',salon_command('gift_buy','{"amount":700}',gen_random_uuid())->>'id');
select pg_temp.actor('owner');
select salon_command('cash',jsonb_build_object('id',pg_temp.v('gift_invoice')),gen_random_uuid());
select pg_temp.actor('alice');
select salon_command('plan_renewal',jsonb_build_object('id',salon_view('wallet')->'subscriptions'->0->>'id','enabled',true),gen_random_uuid());
reset role;
update subscriptions set starts_at=now()-interval '2 months',expires_at=now()-interval '1 second'
 where customer_id=(select id from customers where profile_id=pg_temp.v('alice')::uuid) and status='active';
select salon_tick();
select salon_tick();
set local role authenticated;
select pg_temp.actor('alice');
select is(salon_view('identity')->'terms'->>'tier','PREMIUM','Funded automatic renewal activates the new term');
select is((salon_view('wallet')->'cards'->0->>'balance')::numeric,200::numeric,'Repeated scheduler tick collects the renewal once');
select pg_temp.actor('stylist');
insert into fixture_keys values('leave',salon_command('leave',jsonb_build_object('starts',pg_temp.v('date'),'ends',pg_temp.v('date'),'reason','Test leave'),gen_random_uuid())->>'id');
select pg_temp.actor('owner');
select salon_command('leave_decide',jsonb_build_object('id',pg_temp.v('leave'),'status','approved'),gen_random_uuid());
select pg_temp.actor('alice');
select is(jsonb_array_length(available_slots(jsonb_build_object('service_id',pg_temp.v('service'),'date',pg_temp.v('date')))),0,'Approved leave removes stylist availability');
reset role;
-- Step 3 CRM security, duplicate detection, blank normalization, image access, spending & trigger checks
insert into fixture_keys values('receptionist',gen_random_uuid()::text);
insert into auth.users(id,email,raw_user_meta_data,raw_app_meta_data)
 values(pg_temp.v('receptionist')::uuid,pg_temp.v('receptionist')||'@fixture.invalid','{"full_name":"receptionist"}'::jsonb,'{"salon_staff":true}'::jsonb);
insert into employees(profile_id,branch_id,display_name,designation) values(pg_temp.v('receptionist')::uuid,pg_temp.v('branch')::uuid,'Receptionist','Receptionist');
insert into employee_roles select id,'receptionist' from employees where profile_id=pg_temp.v('receptionist')::uuid;
set local role authenticated;
select pg_temp.actor('alice');
select ok(not private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',false),'Customer cannot read branch customer photos');
select ok(not private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',true),'Customer cannot upload branch customer photos');
select pg_temp.actor('stylist');
select ok(not private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',false),'Stylist without CRM or schedule permission cannot read customer photos');
select pg_temp.actor('receptionist');
select ok(private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',false),'Receptionist with schedule.manage can read customer photos');
select ok(not private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',true),'Receptionist without crm.manage cannot upload customer photos');
select ok((select (row->>'phone') is null and (row->>'email') is null and (row->>'birthday') is null and (row->>'billing_address') is null and (row->>'total_spending') is null
 from jsonb_array_elements(salon_view('people',jsonb_build_object('search','alice'))->'customers') row limit 1),
 'Receptionist without crm.manage cannot see customer PII or spending in people view');
select ok(pg_temp.rejected($q$select salon_command('walk_in','{"name":"Dup Walkin","phone":"+880 1700-000000"}',gen_random_uuid())$q$),'Walk-in rejects duplicate phone matching Auth-linked profile');
insert into fixture_keys values('walkin_blank',salon_command('walk_in','{"name":"Blank Phone Guest","phone":"   "}',gen_random_uuid())->>'id');
select pg_temp.actor('owner');
select ok(private.image_access('customer/'||pg_temp.v('branch')||'/photo.jpg',true),'Owner with crm.manage can upload customer photos');
select ok(pg_temp.rejected($q$select booking_quote(jsonb_build_object('service_id',pg_temp.v('service')))$q$),'Staff booking_quote rejects NULL customer');
select is((select (row->>'total_spending')::numeric from jsonb_array_elements(salon_view('people',jsonb_build_object('search','alice'))->'customers') row limit 1),1600::numeric,'CRM total_spending reflects net settled payments minus refunds without double-counting gift card purchase');
select is((select (row->>'total_visits')::int from jsonb_array_elements(salon_view('people',jsonb_build_object('search','alice'))->'customers') row limit 1),1,'CRM total_visits counts completed branch visits');
select ok(pg_temp.rejected($q$select salon_command('customer_create','{"name":"Dup Phone","phone":"+880 1700-000000"}',gen_random_uuid())$q$),'customer_create rejects formatted duplicate phone matching Auth-linked profile');
select ok(pg_temp.rejected(format('select salon_command(''customer_create'',%L::jsonb,gen_random_uuid())',jsonb_build_object('name','Dup Email','phone','+8801799999999','email',pg_temp.v('alice')||'@fixture.invalid')::text)),'customer_create rejects duplicate email matching Auth-linked profile');
insert into fixture_keys values('crm_customer',salon_command('customer_create','{"name":"CRM Guest","phone":"+8801711111111","email":"   ","billing_address":"  ","billing_city":""}',gen_random_uuid())->>'id');
select ok(pg_temp.rejected($q$select salon_command('walk_in','{"name":"Dup Walkin 2","phone":"+880 1711-111111"}',gen_random_uuid())$q$),'Walk-in rejects duplicate phone matching CRM customer');
select salon_command('customer_edit',jsonb_build_object('id',pg_temp.v('crm_customer'),'email','crm@fixture.invalid','birthday',''),gen_random_uuid());
select salon_command('customer_edit',jsonb_build_object('id',pg_temp.v('crm_customer'),'email','   '),gen_random_uuid());
select ok(pg_temp.rejected(format('select salon_command(''customer_edit'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('crm_customer'),'phone','+8801700000000')::text)),'customer_edit rejects reassigning phone to another customer');
select salon_command('schedule_clear',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',extract(isodow from pg_temp.v('date')::date)::int),gen_random_uuid());
select ok(pg_temp.rejected(format('select salon_command(''schedule_clear'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',extract(isodow from pg_temp.v('date')::date)::int)::text)),'schedule_clear rejects removing an already-absent shift');
reset role;
select is((select phone from customers where id=pg_temp.v('walkin_blank')::uuid),null,'Blank walk-in phone is stored as NULL');
select ok((select email is null and billing_address is null and billing_city is null from customers where id=pg_temp.v('crm_customer')::uuid),'Blank CRM email and address fields normalize to NULL');
select ok(exists(select from audit_logs where operation='customers.insert' and record_id=pg_temp.v('crm_customer')),'Customer creation writes an audit log entry');
select ok(exists(select from audit_logs where operation='customers.update' and record_id=pg_temp.v('crm_customer')),'Customer edit writes an audit log entry');
select ok(exists(select from salon_changes where audience='account' and recipient=pg_temp.v('owner')::uuid),'Customer change invalidates Realtime channel for CRM staff');
-- Phase 1.1 security remediation regression checks:
-- Manager salary privacy, schedule_clear active/in-progress/completed/cancelled guards,
-- CRM contact consistency across profile/signup/auth sync, and finance-only payroll_roster
insert into fixture_keys select n,gen_random_uuid()::text from unnest(array['manager1','manager2','finance_only','other_branch','other_stylist','other_owner']) n;
insert into branches(id,slug,name,timezone) values(pg_temp.v('other_branch')::uuid,'other-'||pg_temp.v('other_branch'),'Other branch','UTC');
insert into auth.users(id,email,raw_user_meta_data,raw_app_meta_data)
 select val::uuid,val||'@fixture.invalid',jsonb_build_object('full_name',key),'{"salon_staff":true}'::jsonb
 from fixture_keys where key in ('manager1','manager2','finance_only','other_stylist','other_owner');
update employees set salary=90000,commission_pct=25 where profile_id=pg_temp.v('owner')::uuid;
update employees set salary=30000,commission_pct=15 where profile_id=pg_temp.v('stylist')::uuid;
insert into employees(profile_id,branch_id,display_name,designation,salary,commission_pct)
 values(pg_temp.v('manager1')::uuid,pg_temp.v('branch')::uuid,'Manager One','Manager',60000,10),
       (pg_temp.v('manager2')::uuid,pg_temp.v('branch')::uuid,'Manager Two','Manager',65000,12),
       (pg_temp.v('finance_only')::uuid,pg_temp.v('branch')::uuid,'Finance Clerk','Accountant',40000,0),
       (pg_temp.v('other_stylist')::uuid,pg_temp.v('other_branch')::uuid,'Other Stylist','Stylist',25000,10),
       (pg_temp.v('other_owner')::uuid,pg_temp.v('other_branch')::uuid,'Other Owner','Owner',95000,25);
insert into employee_roles select id,'manager' from employees where profile_id in (pg_temp.v('manager1')::uuid,pg_temp.v('manager2')::uuid);
insert into employee_roles select id,'senior_stylist' from employees where profile_id=pg_temp.v('other_stylist')::uuid;
insert into employee_roles select id,'owner' from employees where profile_id=pg_temp.v('other_owner')::uuid;
insert into roles values('finance_clerk','Finance Clerk',false) on conflict do nothing;
insert into role_permissions values('finance_clerk','finance.write') on conflict do nothing;
insert into employee_roles select id,'finance_clerk' from employees where profile_id=pg_temp.v('finance_only')::uuid;
insert into fixture_keys select 'owner_id',id::text from employees where profile_id=pg_temp.v('owner')::uuid;
insert into fixture_keys select 'manager1_id',id::text from employees where profile_id=pg_temp.v('manager1')::uuid;
insert into fixture_keys select 'manager2_id',id::text from employees where profile_id=pg_temp.v('manager2')::uuid;
insert into fixture_keys select 'other_stylist_id',id::text from employees where profile_id=pg_temp.v('other_stylist')::uuid;
insert into fixture_keys select 'other_owner_id',id::text from employees where profile_id=pg_temp.v('other_owner')::uuid;
set local role authenticated;
-- 1. Manager salary privacy & cross-branch target verification (RLS + can_view_compensation + salon_view('team'))
select pg_temp.actor('owner');
select is((select count(*) from employees where id in (pg_temp.v('owner_id')::uuid,pg_temp.v('manager1_id')::uuid,pg_temp.v('manager2_id')::uuid,pg_temp.v('stylist_id')::uuid)),4::bigint,'Owner sees all branch employees via staff_payroll RLS');
select ok(private.can_view_compensation(pg_temp.v('manager1_id')::uuid,pg_temp.v('branch')::uuid),'Owner passes can_view_compensation for same-branch manager');
select ok(not private.can_view_compensation(pg_temp.v('other_stylist_id')::uuid,pg_temp.v('branch')::uuid),'Owner cannot probe other-branch employee by passing own branch_id');
select ok(not private.can_view_compensation(pg_temp.v('other_stylist_id')::uuid,pg_temp.v('other_branch')::uuid),'Owner cannot view other-branch employee compensation');
select ok((select (row->>'salary')::numeric=60000 and (row->>'commission_pct')::numeric=10 from jsonb_array_elements(salon_view('team')->'employees') row where row->>'id'=pg_temp.v('manager1_id')),'Owner sees Manager salary and commission in team view');
select pg_temp.actor('manager1');
select is((select count(*) from employees where id in (pg_temp.v('owner_id')::uuid,pg_temp.v('manager2_id')::uuid)),0::bigint,'Manager cannot read Owner or other Manager rows via staff_payroll RLS');
select is((select count(*) from employees where id in (pg_temp.v('manager1_id')::uuid,pg_temp.v('stylist_id')::uuid)),2::bigint,'Manager can read own and regular employee rows via staff_payroll RLS');
select ok(not private.can_view_compensation(pg_temp.v('other_stylist_id')::uuid,pg_temp.v('branch')::uuid),'Manager cannot probe other-branch regular employee with own branch_id');
select ok(not private.can_view_compensation(pg_temp.v('other_owner_id')::uuid,pg_temp.v('branch')::uuid),'Manager cannot probe other-branch privileged employee with own branch_id');
select ok(not private.can_view_compensation(pg_temp.v('owner_id')::uuid,pg_temp.v('branch')::uuid),'Manager fails can_view_compensation for same-branch Owner');
select ok(private.can_view_compensation(pg_temp.v('manager1_id')::uuid,pg_temp.v('branch')::uuid),'Manager passes can_view_compensation for self');
select ok(private.can_view_compensation(pg_temp.v('stylist_id')::uuid,pg_temp.v('branch')::uuid),'Manager passes can_view_compensation for same-branch regular employee');
select ok((select (row->>'salary') is null and (row->>'commission_pct') is null from jsonb_array_elements(salon_view('team')->'employees') row where row->>'id'=pg_temp.v('owner_id')),'Manager cannot see Owner salary or commission in team view');
select ok((select (row->>'salary') is null and (row->>'commission_pct') is null from jsonb_array_elements(salon_view('team')->'employees') row where row->>'id'=pg_temp.v('manager2_id')),'Manager cannot see another Manager salary or commission in team view');
select ok((select (row->>'salary')::numeric=60000 and (row->>'commission_pct')::numeric=10 from jsonb_array_elements(salon_view('team')->'employees') row where row->>'id'=pg_temp.v('manager1_id')),'Manager can see own salary and commission in team view');
select ok((select (row->>'salary')::numeric=30000 and (row->>'commission_pct')::numeric=15 from jsonb_array_elements(salon_view('team')->'employees') row where row->>'id'=pg_temp.v('stylist_id')),'Manager can see regular employee salary and commission in team view');
select pg_temp.actor('stylist');
select is((select count(*) from employees),0::bigint,'Regular employee without salary.self cannot read employees via staff_payroll RLS');
select ok(not private.can_view_compensation(pg_temp.v('stylist_id')::uuid,pg_temp.v('branch')::uuid),'Regular employee without salary.self fails can_view_compensation for self');
select ok(pg_temp.rejected($q$select salon_view('team')$q$),'Regular employee cannot call team view');
select pg_temp.actor('owner');
select salon_command('permission','{"role":"senior_stylist","permission":"salary.self","enabled":true}',gen_random_uuid());
select pg_temp.actor('stylist');
select ok(private.can_view_compensation(pg_temp.v('stylist_id')::uuid,pg_temp.v('branch')::uuid),'Regular employee with salary.self passes can_view_compensation for self');
select is((select count(*) from employees),1::bigint,'Regular employee with salary.self sees only own row via staff_payroll RLS');
select ok(not private.can_view_compensation(pg_temp.v('owner_id')::uuid,pg_temp.v('branch')::uuid),'Regular employee with salary.self still cannot view Owner compensation');
-- 2. Finance-only payroll_roster access without staff.manage or salary exposure
select pg_temp.actor('finance_only');
select ok(pg_temp.rejected($q$select salon_view('team')$q$),'Finance-only role cannot access staff.manage team view');
select ok(jsonb_array_length(salon_view('payroll_roster')->'employees')>=4,'Finance-only role can load payroll_roster');
select ok((select bool_and((row->'salary') is null and (row->'commission_pct') is null and (row->'phone') is null and (row->'email') is null) from jsonb_array_elements(salon_view('payroll_roster')->'employees') row),'payroll_roster omits salary, commission, phone, and email');
-- 3. Schedule removal & edit protection for future, in-progress, completed, cancelled, same-day, and midnight-crossing appointments
reset role;
-- Anchor sched_day to UTC today so [now()-15m, now()+30m) overlaps [00:00, 23:59) at every second of the UTC day (including 00:00-00:15 UTC)
insert into fixture_keys values('sched_day',extract(isodow from (now() at time zone 'UTC')::date)::text);
delete from employee_schedules where employee_id=pg_temp.v('stylist_id')::uuid and weekday=pg_temp.v('sched_day')::int;
insert into employee_schedules(employee_id,weekday,opens,closes) values(pg_temp.v('stylist_id')::uuid,pg_temp.v('sched_day')::int,'00:00','23:59');
-- Future overlapping confirmed appointment blocks schedule_clear
insert into fixture_keys values('sched_future',gen_random_uuid()::text);
insert into appointments(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values(pg_temp.v('sched_future')::uuid,pg_temp.v('branch')::uuid,(select id from customers where profile_id=pg_temp.v('bob')::uuid),pg_temp.v('stylist_id')::uuid,
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' + interval '7 days 10 hours',
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' + interval '7 days 11 hours',
  'confirmed','{}'::jsonb,500);
set local role authenticated;
select pg_temp.actor('owner');
-- Normal same-day schedule edit covering existing 10:00-11:00 visit succeeds
select salon_command('schedule',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int,'opens','09:00','closes','18:00'),gen_random_uuid());
-- Narrowing same-day shift to exclude 10:00-11:00 visit is rejected
select ok(pg_temp.rejected(format('select salon_command(''schedule'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int,'opens','11:00','closes','18:00')::text)),'schedule rejects narrowing shift past same-day active appointment');
-- Restoring wide shift for in-progress test
select salon_command('schedule',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int,'opens','00:00','closes','23:59'),gen_random_uuid());
select ok(pg_temp.rejected(format('select salon_command(''schedule_clear'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int)::text)),'schedule_clear blocks removing shift with future overlapping appointment');
-- Cancelling future appointment unblocks shift removal
reset role;
update appointments set status='cancelled' where id=pg_temp.v('sched_future')::uuid;
-- In-progress overlapping appointment (started, not yet ended) blocks schedule_clear
insert into fixture_keys values('sched_inprog',gen_random_uuid()::text);
insert into appointments(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values(pg_temp.v('sched_inprog')::uuid,pg_temp.v('branch')::uuid,(select id from customers where profile_id=pg_temp.v('bob')::uuid),pg_temp.v('stylist_id')::uuid,
  now()-interval '15 minutes',now()+interval '30 minutes','in_progress','{}'::jsonb,500);
set local role authenticated;
select pg_temp.actor('owner');
select ok(pg_temp.rejected(format('select salon_command(''schedule_clear'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int)::text)),'schedule_clear blocks removing shift with in-progress overlapping appointment');
-- Completing the appointment (even before scheduled ends_at) allows schedule_clear alongside cancelled future visit
reset role;
update appointments set status='completed' where id=pg_temp.v('sched_inprog')::uuid;
set local role authenticated;
select pg_temp.actor('owner');
select salon_command('schedule_clear',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',pg_temp.v('sched_day')::int),gen_random_uuid());
-- Midnight-crossing appointment: Monday 23:30 to Tuesday 00:30 UTC
reset role;
insert into fixture_keys values('next_monday',(date_trunc('day',now() at time zone 'UTC')::date + ((8 - extract(isodow from (now() at time zone 'UTC')::date)::int) % 7) + 7)::text);
delete from employee_schedules where employee_id=pg_temp.v('stylist_id')::uuid and weekday in (1,2);
insert into employee_schedules(employee_id,weekday,opens,closes) values
 (pg_temp.v('stylist_id')::uuid,1,'22:00','23:59'),
 (pg_temp.v('stylist_id')::uuid,2,'00:00','08:00');
insert into fixture_keys values('sched_midnight',gen_random_uuid()::text);
insert into appointments(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values(pg_temp.v('sched_midnight')::uuid,pg_temp.v('branch')::uuid,(select id from customers where profile_id=pg_temp.v('bob')::uuid),pg_temp.v('stylist_id')::uuid,
  (pg_temp.v('next_monday')::date + time '23:30') at time zone 'UTC',
  ((pg_temp.v('next_monday')::date + 1) + time '00:30') at time zone 'UTC',
  'confirmed','{}'::jsonb,500);
set local role authenticated;
select pg_temp.actor('owner');
select ok(pg_temp.rejected(format('select salon_command(''schedule_clear'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',2)::text)),'schedule_clear blocks removing Tuesday shift overlapping Monday 23:30-Tuesday 00:30 appointment');
select ok(pg_temp.rejected(format('select salon_command(''schedule'',%L::jsonb,gen_random_uuid())',jsonb_build_object('employee_id',pg_temp.v('stylist_id'),'weekday',1,'opens','22:00','closes','23:59')::text)),'schedule rejects Monday shift closing before midnight-crossing appointment end');
-- 4. CRM contact consistency & preferred_stylist blank normalization across profile, Auth signup, and Auth email/phone sync
select pg_temp.actor('bob');
select ok(pg_temp.rejected($q$select salon_command('profile','{"phone":"+880 1711-111111"}',gen_random_uuid())$q$),'Customer profile update rejects duplicate phone matching CRM customer');
select salon_command('profile',jsonb_build_object('preferred_stylist',pg_temp.v('stylist_id')),gen_random_uuid());
select salon_command('profile','{"preferred_stylist":""}',gen_random_uuid());
select salon_command('profile','{"preferred_stylist":"   "}',gen_random_uuid());
select ok(pg_temp.rejected($q$select salon_command('profile','{"preferred_stylist":"not-a-uuid"}',gen_random_uuid())$q$),'Customer profile update rejects invalid non-empty preferred_stylist UUID');
select ok(pg_temp.rejected(format('select salon_command(''profile'',%L::jsonb,gen_random_uuid())',jsonb_build_object('preferred_stylist',gen_random_uuid())::text)),'Customer profile update rejects unknown preferred_stylist UUID');
reset role;
select is((select preferred_stylist from customers where profile_id=pg_temp.v('bob')::uuid),null,'Empty and whitespace-only preferred_stylist values normalize to NULL');
-- Auth signup with existing flagship CRM customer phone is rejected (no duplicate customer row)
insert into customers(branch_id,display_name,phone) select id,'Flagship CRM Guest','+8801722222222' from branches where slug='flagship';
select ok(pg_temp.rejected(format($q$insert into auth.users(id,email,phone,raw_user_meta_data,raw_app_meta_data) values(%L::uuid,%L,'+880 1722-222222','{"full_name":"Dup Signup"}'::jsonb,'{}'::jsonb)$q$,gen_random_uuid(),gen_random_uuid()::text||'@fixture.invalid')),'Auth signup rejects duplicate phone matching existing CRM customer');
-- Auth email update colliding with a CRM-only customer (not in auth.users) is rejected by sync_auth_contact
update customers set email='crm-sync@fixture.invalid' where id=pg_temp.v('crm_customer')::uuid;
select ok(pg_temp.rejected(format($q$update auth.users set email='crm-sync@fixture.invalid' where id=%L::uuid$q$,pg_temp.v('bob'))),'Auth email update rejects duplicate email matching CRM-only customer');
-- 5. Covering index on refunds(payment_id) exists
select ok(exists(select 1 from pg_indexes where schemaname='public' and tablename='refunds' and indexname='refunds_payment_id_idx'),'Covering index refunds_payment_id_idx exists on public.refunds');
-- 6. Track A: checked_in -> cancelled (schedule.manage only, branch isolation, audit log, slot release) + staff photo_path in identity
insert into fixture_keys select n,gen_random_uuid()::text from unnest(array['visit_ci','visit_ci_rebook']) n;
insert into appointments(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values(pg_temp.v('visit_ci')::uuid,pg_temp.v('branch')::uuid,(select id from customers where profile_id=pg_temp.v('bob')::uuid),pg_temp.v('stylist_id')::uuid,
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' - interval '1 day' + interval '10 hours',
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' - interval '1 day' + interval '10 hours 45 minutes',
  'confirmed','{"commission_pct":15,"points_per_unit":0.1}'::jsonb,500);
update employees set photo_path='team/'||pg_temp.v('branch')||'/stylist.jpg' where id=pg_temp.v('stylist_id')::uuid;
set local role authenticated;
select pg_temp.actor('owner');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit_ci'),'status','checked_in'),gen_random_uuid());
select pg_temp.actor('stylist');
select is(salon_view('identity')->'staff'->>'photo_path','team/'||pg_temp.v('branch')||'/stylist.jpg','Identity exposes staff photo_path for Account screen');
select ok(pg_temp.rejected(format('select salon_command(''visit_status'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('visit_ci'),'status','cancelled')::text)),'Assigned stylist without schedule.manage cannot cancel a checked_in visit');
select pg_temp.actor('bob');
select ok(pg_temp.rejected(format('select salon_command(''visit_status'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('visit_ci'),'status','cancelled')::text)),'Customer cannot cancel a checked_in visit');
select pg_temp.actor('other_owner');
select ok(pg_temp.rejected(format('select salon_command(''visit_status'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('visit_ci'),'status','cancelled')::text)),'Other-branch owner cannot cancel a checked_in visit across branches');
select pg_temp.actor('owner');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit_ci'),'status','cancelled'),gen_random_uuid());
reset role;
select is((select status from appointments where id=pg_temp.v('visit_ci')::uuid),'cancelled','Staff with schedule.manage can cancel a checked_in visit');
select ok(exists(select from audit_logs where operation='appointments.update' and record_id=pg_temp.v('visit_ci')),'Cancelling a checked_in visit writes an audit log entry');
-- Rebooking the exact released interval succeeds without exclusion_violation, and non-cancellable states stay blocked
insert into appointments(id,branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values(pg_temp.v('visit_ci_rebook')::uuid,pg_temp.v('branch')::uuid,(select id from customers where profile_id=pg_temp.v('bob')::uuid),pg_temp.v('stylist_id')::uuid,
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' - interval '1 day' + interval '10 hours',
  date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' - interval '1 day' + interval '10 hours 45 minutes',
  'confirmed','{"commission_pct":15,"points_per_unit":0.1}'::jsonb,500);
set local role authenticated;
select pg_temp.actor('owner');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit_ci_rebook'),'status','checked_in'),gen_random_uuid());
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit_ci_rebook'),'status','in_progress'),gen_random_uuid());
select ok(pg_temp.rejected(format('select salon_command(''visit_status'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('visit_ci_rebook'),'status','cancelled')::text)),'in_progress visit cannot be cancelled even with schedule.manage');
select salon_command('visit_status',jsonb_build_object('id',pg_temp.v('visit_ci_rebook'),'status','completed'),gen_random_uuid());
select ok(pg_temp.rejected(format('select salon_command(''visit_status'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('visit_ci_rebook'),'status','cancelled')::text)),'completed visit cannot be cancelled');
-- 7. CRM employee exclusion, flexible phone/email/wildcard search, and desk membership tier assignment
reset role;
-- Give ELITE a 20% discount in this fixture branch to verify REGULAR (0%) / PREMIUM (10%) / ELITE (20%) quotes
update membership_benefits set discount_pct=20 where branch_id=pg_temp.v('branch')::uuid and tier='ELITE';
-- Simulate a legacy/promoted employee who also happens to have a row in public.customers
insert into fixture_keys values('staff_cust_leak',gen_random_uuid()::text);
insert into customers(id,profile_id,branch_id,display_name,phone,email)
 values(pg_temp.v('staff_cust_leak')::uuid,pg_temp.v('stylist')::uuid,pg_temp.v('branch')::uuid,'Stylist Leak Check','+8801788888888','leak-staff@fixture.invalid');
set local role authenticated;
select pg_temp.actor('owner');
-- Record baseline revenue & CRM customer count before desk tier assignments
insert into fixture_keys values('base_rev',(salon_view('report')->>'revenue'));
insert into fixture_keys values('base_cust_count',(salon_view('report')->>'customers'));
select ok(not exists(select 1 from jsonb_array_elements(salon_view('people')->'customers') row where row->>'id'=pg_temp.v('staff_cust_leak')),'Employee profile never appears in unfiltered CRM people view');
select ok(not exists(select 1 from jsonb_array_elements(salon_view('people',jsonb_build_object('search','Stylist Leak'))->'customers') row where row->>'id'=pg_temp.v('staff_cust_leak')),'Employee profile never appears when searched by name');
select ok(not exists(select 1 from jsonb_array_elements(salon_view('people',jsonb_build_object('search','01788888888'))->'customers') row where row->>'id'=pg_temp.v('staff_cust_leak')),'Employee profile never appears when searched by phone');
select ok(not exists(select 1 from jsonb_array_elements(salon_view('people',jsonb_build_object('search','leak-staff'))->'customers') row where row->>'id'=pg_temp.v('staff_cust_leak')),'Employee profile never appears when searched by email');
select ok(pg_temp.rejected(format('select booking_quote(%L::jsonb)',jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('staff_cust_leak'))::text)),'booking_quote rejects employee-linked customer record');
select ok(pg_temp.rejected(format('select salon_command(''customer_membership_set'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('staff_cust_leak'),'membership_tier','ELITE')::text)),'customer_membership_set rejects employee-linked customer record');
-- Flexible CRM search: name, formatted phone, local BD 017... phone, partial digits, email, wildcard escape, and blank filters
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','CRM Guest'))->'customers'),1,'CRM search matches customer by name');
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','+880 1711-111111'))->'customers'),1,'CRM search matches formatted international phone');
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','01711111111'))->'customers'),1,'CRM search matches local 017 phone against +880 stored number');
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','1711111'))->'customers'),1,'CRM search matches partial phone digits');
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','crm-sync@fixture.invalid'))->'customers'),1,'CRM search matches customer email');
select is(jsonb_array_length(salon_view('people',jsonb_build_object('search','%'))->'customers'),0,'CRM search escapes LIKE wildcard characters');
select ok(jsonb_array_length(salon_view('people',jsonb_build_object('search','','tier','','inactive_days',''))->'customers')>=1,'CRM search handles empty string tier and inactive_days filters safely');
-- Authorized desk customer creation with PREMIUM/ELITE tiers + default REGULAR
insert into fixture_keys values('tier_default_cust',salon_command('customer_create','{"name":"Default Tier Guest","phone":"+8801733333331"}',gen_random_uuid())->>'id');
insert into fixture_keys values('tier_premium_cust',salon_command('customer_create','{"name":"Premium Desk Guest","phone":"+8801733333332","membership_tier":"PREMIUM"}',gen_random_uuid())->>'id');
insert into fixture_keys values('tier_elite_walkin',salon_command('walk_in','{"name":"Elite Walkin Guest","phone":"+8801733333333","membership_tier":"ELITE"}',gen_random_uuid())->>'id');
select is((booking_quote(jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('tier_default_cust')))->>'total')::numeric,1000::numeric,'Default customer_create assigns REGULAR tier (0% discount)');
select is((booking_quote(jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('tier_premium_cust')))->>'total')::numeric,900::numeric,'customer_create with PREMIUM applies 10% booking quote discount');
select is((booking_quote(jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('tier_elite_walkin')))->>'total')::numeric,800::numeric,'walk_in with ELITE applies 20% booking quote discount');
select ok(pg_temp.rejected(format('select salon_command(''customer_membership_set'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('tier_default_cust'),'membership_tier','VIP')::text)),'Invalid membership tier is rejected');
-- Switch tiers as Owner and Receptionist (schedule.manage)
select salon_command('customer_membership_set',jsonb_build_object('id',pg_temp.v('tier_elite_walkin'),'membership_tier','REGULAR'),gen_random_uuid());
select is((booking_quote(jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('tier_elite_walkin')))->>'total')::numeric,1000::numeric,'Downgrading walk-in to REGULAR removes discount immediately');
select pg_temp.actor('receptionist');
select salon_command('customer_membership_set',jsonb_build_object('id',pg_temp.v('tier_elite_walkin'),'membership_tier','ELITE'),gen_random_uuid());
select is((booking_quote(jsonb_build_object('service_id',pg_temp.v('service'),'customer_id',pg_temp.v('tier_elite_walkin')))->>'total')::numeric,800::numeric,'Receptionist with schedule.manage can switch customer tier to ELITE');
-- Unauthorized roles rejected
select pg_temp.actor('alice');
select ok(pg_temp.rejected(format('select salon_command(''customer_membership_set'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('tier_default_cust'),'membership_tier','ELITE')::text)),'Customer cannot escalate membership tier');
select pg_temp.actor('stylist');
select ok(pg_temp.rejected(format('select salon_command(''customer_membership_set'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('tier_default_cust'),'membership_tier','ELITE')::text)),'Stylist without crm.manage/schedule.manage cannot change membership tier');
select pg_temp.actor('other_owner');
select ok(pg_temp.rejected(format('select salon_command(''customer_membership_set'',%L::jsonb,gen_random_uuid())',jsonb_build_object('id',pg_temp.v('tier_default_cust'),'membership_tier','ELITE')::text)),'Other-branch owner cannot change customer membership tier across branches');
-- Revenue and customer spending remain undistorted by desk tier assignments; audit log written
select pg_temp.actor('owner');
select is((salon_view('report')->>'revenue')::numeric,pg_temp.v('base_rev')::numeric,'Desk membership assignments do not create fake revenue');
select is((salon_view('report')->>'customers')::int,pg_temp.v('base_cust_count')::int+3,'Report customer count excludes employee record and counts only the 3 new customers');
select is((select (row->>'total_spending')::numeric from jsonb_array_elements(salon_view('people',jsonb_build_object('search','Elite Walkin Guest'))->'customers') row limit 1),0::numeric,'Desk ELITE assignment leaves customer total_spending at 0');
-- CRM Tier & Activity filter assertions (effective tier includes active paid subscription + desk membership_tier)
insert into fixture_keys values('tier_sub_cust',salon_command('customer_create','{"name":"Paid Sub Regular Base","phone":"+8801733333334","membership_tier":"REGULAR"}',gen_random_uuid())->>'id');
reset role;
insert into subscriptions(customer_id,plan_id,status,starts_at,expires_at,terms)
 values(pg_temp.v('tier_sub_cust')::uuid,pg_temp.v('plan')::uuid,'active',now()-interval '1 day',now()+interval '29 days',jsonb_build_object('tier','premium','discount_pct',10,'points_per_unit',0.1));
update customers set created_at=now()-interval '45 days' where id=pg_temp.v('tier_sub_cust')::uuid;
select pg_temp.actor('owner');
select ok(
 exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"REGULAR"}')->'customers') r where r->>'id'=pg_temp.v('tier_default_cust'))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"REGULAR"}')->'customers') r where r->>'id' in (pg_temp.v('tier_premium_cust'),pg_temp.v('tier_elite_walkin'),pg_temp.v('tier_sub_cust'),pg_temp.v('staff_cust_leak')))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"REGULAR"}')->'customers') r where r->>'tier'<>'REGULAR'),
 'CRM tier=REGULAR returns only effective REGULAR customers and excludes employees');
select ok(
 exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"PREMIUM"}')->'customers') r where r->>'id'=pg_temp.v('tier_premium_cust'))
 and exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"PREMIUM"}')->'customers') r where r->>'id'=pg_temp.v('tier_sub_cust'))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"PREMIUM"}')->'customers') r where r->>'id' in (pg_temp.v('tier_default_cust'),pg_temp.v('tier_elite_walkin')))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"PREMIUM"}')->'customers') r where r->>'tier'<>'PREMIUM'),
 'CRM tier=PREMIUM matches both desk-assigned PREMIUM and active paid subscription overriding REGULAR');
select ok(
 exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"ELITE"}')->'customers') r where r->>'id'=pg_temp.v('tier_elite_walkin'))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"ELITE"}')->'customers') r where r->>'id' in (pg_temp.v('tier_default_cust'),pg_temp.v('tier_premium_cust'),pg_temp.v('tier_sub_cust')))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"tier":"ELITE"}')->'customers') r where r->>'tier'<>'ELITE'),
 'CRM tier=ELITE returns only effective ELITE customers');
select is(
 jsonb_array_length(salon_view('people','{"tier":"premium"}')->'customers'),
 jsonb_array_length(salon_view('people','{"tier":"PREMIUM"}')->'customers'),
 'CRM tier filter is case-insensitive');
select is(
 jsonb_array_length(salon_view('people','{"tier":"ALL"}')->'customers'),
 jsonb_array_length(salon_view('people')->'customers'),
 'CRM tier=ALL matches unfiltered people view');
select is(
 jsonb_array_length(salon_view('people','{"tier":"All Tiers"}')->'customers'),
 jsonb_array_length(salon_view('people')->'customers'),
 'CRM tier=All Tiers matches unfiltered people view');
select ok(
 exists(select 1 from jsonb_array_elements(salon_view('people','{"inactive_days":"30"}')->'customers') r where r->>'id'=pg_temp.v('tier_sub_cust'))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"inactive_days":"30"}')->'customers') r where r->>'id'=pg_temp.v('tier_default_cust'))
 and not exists(select 1 from jsonb_array_elements(salon_view('people','{"inactive_days":"30"}')->'customers') r where r->>'display_name'='alice'),
 'CRM inactive_days=30 includes aged inactive customers and excludes new and recently visited customers');
select is(
 jsonb_array_length(salon_view('people','{"tier":"PREMIUM","inactive_days":"30"}')->'customers'),
 1,
 'CRM combines tier=PREMIUM and inactive_days=30 accurately');
select is(
 jsonb_array_length(salon_view('people','{"inactive_days":"0"}')->'customers'),
 jsonb_array_length(salon_view('people')->'customers'),
 'CRM inactive_days=0 is safely treated as unfiltered');
select is(
 jsonb_array_length(salon_view('people','{"inactive_days":"invalid"}')->'customers'),
 jsonb_array_length(salon_view('people')->'customers'),
 'CRM non-numeric inactive_days does not throw 22P02 and is treated as unfiltered');
reset role;
select ok(exists(select 1 from audit_logs where operation='customers.update' and record_id=pg_temp.v('tier_elite_walkin')),'customer_membership_set writes an audit log entry');

-- ============================================================================
-- Owner-only customer & staff deletion (individual + batch, FK & preservation)
-- ============================================================================
insert into fixture_keys select n,gen_random_uuid()::text from unnest(array[
 'del_mgr','del_barber','del_owner2','del_cust_auth','del_cust_surviving','del_walkin_1','del_walkin_2'
]) n;

-- Create Manager, Barber, and second Owner accounts
insert into auth.users(id,email,raw_user_meta_data,raw_app_meta_data) values
 (pg_temp.v('del_mgr')::uuid,'del.mgr@fixture.invalid','{"full_name":"Delete Test Manager"}'::jsonb,'{"salon_staff":true}'::jsonb),
 (pg_temp.v('del_barber')::uuid,'del.barber@fixture.invalid','{"full_name":"Delete Test Barber"}'::jsonb,'{"salon_staff":true}'::jsonb),
 (pg_temp.v('del_owner2')::uuid,'del.owner2@fixture.invalid','{"full_name":"Second Owner"}'::jsonb,'{"salon_staff":true}'::jsonb);

insert into employees(profile_id,branch_id,display_name,designation,salary,commission_pct) values
 (pg_temp.v('del_mgr')::uuid,pg_temp.v('branch')::uuid,'Delete Test Manager','Manager',40000,0),
 (pg_temp.v('del_barber')::uuid,pg_temp.v('branch')::uuid,'Delete Test Barber','Barber',20000,15),
 (pg_temp.v('del_owner2')::uuid,pg_temp.v('branch')::uuid,'Second Owner','Co-Owner',50000,0);

insert into fixture_keys select 'del_mgr_emp',id::text from employees where profile_id=pg_temp.v('del_mgr')::uuid;
insert into fixture_keys select 'del_barber_emp',id::text from employees where profile_id=pg_temp.v('del_barber')::uuid;
insert into fixture_keys select 'del_owner2_emp',id::text from employees where profile_id=pg_temp.v('del_owner2')::uuid;
insert into fixture_keys select 'owner_emp',id::text from employees where profile_id=pg_temp.v('owner')::uuid;

insert into employee_roles(employee_id,role_code) values
 (pg_temp.v('del_mgr_emp')::uuid,'manager'),
 (pg_temp.v('del_barber_emp')::uuid,'barber'),
 (pg_temp.v('del_owner2_emp')::uuid,'owner');

-- Populate staff operational rows for del_barber and del_mgr
insert into skills(name) values('DeleteTestFade') on conflict(name) do nothing;
insert into employee_skills(employee_id,skill_id) select pg_temp.v('del_barber_emp')::uuid,id from skills where name='DeleteTestFade';
insert into employee_schedules(employee_id,weekday,opens,closes) values (pg_temp.v('del_barber_emp')::uuid,2,'10:00','18:00');
insert into employee_attendance(employee_id,clock_in,clock_out) values (pg_temp.v('del_barber_emp')::uuid,now()-interval '2 days',now()-interval '2 days'+interval '6 hours');
insert into leave_requests(employee_id,starts,ends,reason) values (pg_temp.v('del_barber_emp')::uuid,current_date+10,current_date+11,'Family trip');
insert into salary_records(employee_id,amount,period) values (pg_temp.v('del_barber_emp')::uuid,20000,date_trunc('month',current_date)::date);
insert into inventory_movements(product_id,kind,delta,unit_cost,note,actor) values (pg_temp.v('product')::uuid,'purchase',3,10,'Manager restock',pg_temp.v('del_mgr')::uuid);
insert into private.devices(token,profile_id) values ('tok-del-barber',pg_temp.v('del_barber')::uuid);
insert into notifications(profile_id,topic,title,body,event_key) values (pg_temp.v('del_barber')::uuid,'operations','Shift','Hello','del-barber-notif-1');
insert into private.outbox(notification_id,token) select id,'tok-del-barber' from notifications where event_key='del-barber-notif-1';
-- Legacy orphan customer row tied to del_barber profile (must be blocked in customers_delete, cleaned in staff_delete)
insert into customers(profile_id,branch_id,display_name) values (pg_temp.v('del_barber')::uuid,pg_temp.v('branch')::uuid,'Barber Orphan Customer');
insert into fixture_keys select 'barber_orphan_cust',id::text from customers where profile_id=pg_temp.v('del_barber')::uuid;
insert into loyalty_accounts(customer_id,points) values (pg_temp.v('barber_orphan_cust')::uuid,5);

-- Create richly linked customer + surviving referred customer + 2 walk-ins for batch delete
insert into auth.users(id,email,phone,raw_user_meta_data,raw_app_meta_data) values
 (pg_temp.v('del_cust_auth')::uuid,'del.cust@fixture.invalid','+8801799900001','{"full_name":"Delete Rich Customer"}'::jsonb,'{}'::jsonb),
 (pg_temp.v('del_cust_surviving')::uuid,'surv.cust@fixture.invalid','+8801799900002','{"full_name":"Surviving Referred Customer"}'::jsonb,'{}'::jsonb);
update customers set branch_id=pg_temp.v('branch')::uuid where profile_id in (pg_temp.v('del_cust_auth')::uuid,pg_temp.v('del_cust_surviving')::uuid);
insert into fixture_keys select 'del_rich_cust',id::text from customers where profile_id=pg_temp.v('del_cust_auth')::uuid;
insert into fixture_keys select 'surv_cust',id::text from customers where profile_id=pg_temp.v('del_cust_surviving')::uuid;

update customers set referred_by=pg_temp.v('del_rich_cust')::uuid, preferred_stylist=pg_temp.v('del_barber_emp')::uuid
 where id=pg_temp.v('surv_cust')::uuid;

-- Add full dependent graph on del_rich_cust
insert into favorite_services(customer_id,service_id) values (pg_temp.v('del_rich_cust')::uuid,pg_temp.v('service')::uuid);
insert into favorite_stylists(customer_id,employee_id) values (pg_temp.v('del_rich_cust')::uuid,pg_temp.v('del_barber_emp')::uuid);
insert into favorite_stylists(customer_id,employee_id) values (pg_temp.v('surv_cust')::uuid,pg_temp.v('del_barber_emp')::uuid);
insert into support_tickets(customer_id,message) values (pg_temp.v('del_rich_cust')::uuid,'Need help');
insert into loyalty_transactions(customer_id,points,reason,event_key) values (pg_temp.v('del_rich_cust')::uuid,25,'Bonus','del-cust-pts-1');
insert into rewards(branch_id,name,points,active) values (pg_temp.v('branch')::uuid,'Free Wash DelTest',10,true);
insert into reward_vouchers(reward_id,customer_id,name,points)
 select id,pg_temp.v('del_rich_cust')::uuid,'Free Wash DelTest',10 from rewards where name='Free Wash DelTest' and branch_id=pg_temp.v('branch')::uuid limit 1;
insert into gift_cards(customer_id,branch_id,face_value,balance,active)
 values (pg_temp.v('del_rich_cust')::uuid,pg_temp.v('branch')::uuid,500,500,true);
insert into subscriptions(customer_id,plan_id,status,starts_at,expires_at,terms)
 values (pg_temp.v('del_rich_cust')::uuid,pg_temp.v('plan')::uuid,'active',now()-interval '1 day',now()+interval '29 days','{"tier":"PREMIUM","months":1,"price":500}'::jsonb);
insert into private.devices(token,profile_id) values ('tok-del-cust',pg_temp.v('del_cust_auth')::uuid);
insert into notifications(profile_id,topic,title,body,event_key) values (pg_temp.v('del_cust_auth')::uuid,'offers','Welcome','Hi','del-cust-notif-1');
insert into private.outbox(notification_id,token) select id,'tok-del-cust' from notifications where event_key='del-cust-notif-1';

-- Historical completed paid appointment for del_rich_cust (will be deleted with del_rich_cust)
insert into appointments(branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values (pg_temp.v('branch')::uuid,pg_temp.v('del_rich_cust')::uuid,pg_temp.v('del_barber_emp')::uuid,
  now()-interval '5 days',now()-interval '5 days'+interval '45 minutes','completed','{"commission_pct":15,"points_per_unit":0.1}'::jsonb,800);
insert into fixture_keys select 'del_cust_appt',id::text from appointments where customer_id=pg_temp.v('del_rich_cust')::uuid limit 1;
insert into appointment_services(appointment_id,service_id,name,list_price,minutes)
 values (pg_temp.v('del_cust_appt')::uuid,pg_temp.v('service')::uuid,'Test cut',800,45);
insert into reviews(appointment_id,customer_id,rating,comment)
 values (pg_temp.v('del_cust_appt')::uuid,pg_temp.v('del_rich_cust')::uuid,5,'Great');
insert into payments(branch_id,customer_id,appointment_id,amount,currency,method,status,paid_at)
 values (pg_temp.v('branch')::uuid,pg_temp.v('del_rich_cust')::uuid,pg_temp.v('del_cust_appt')::uuid,800,'BDT','cash','successful',now()-interval '5 days');
insert into employee_commissions(employee_id,payment_id,amount,event_key)
 select pg_temp.v('del_barber_emp')::uuid,id,120,'del-cust-comm-1' from payments where appointment_id=pg_temp.v('del_cust_appt')::uuid;

-- Historical completed paid appointment for surv_cust with del_barber (MUST BE PRESERVED after staff_delete!)
insert into appointments(branch_id,customer_id,employee_id,starts_at,ends_at,status,snapshot,total)
 values (pg_temp.v('branch')::uuid,pg_temp.v('surv_cust')::uuid,pg_temp.v('del_barber_emp')::uuid,
  now()-interval '4 days',now()-interval '4 days'+interval '45 minutes','completed','{"commission_pct":15,"points_per_unit":0.1}'::jsonb,900);
insert into fixture_keys select 'surv_barber_appt',id::text from appointments where customer_id=pg_temp.v('surv_cust')::uuid limit 1;
insert into appointment_services(appointment_id,service_id,name,list_price,minutes)
 values (pg_temp.v('surv_barber_appt')::uuid,pg_temp.v('service')::uuid,'Test cut',900,45);
insert into payments(branch_id,customer_id,appointment_id,amount,currency,method,status,paid_at)
 values (pg_temp.v('branch')::uuid,pg_temp.v('surv_cust')::uuid,pg_temp.v('surv_barber_appt')::uuid,900,'BDT','cash','successful',now()-interval '4 days');
insert into fixture_keys select 'surv_barber_pay',id::text from payments where appointment_id=pg_temp.v('surv_barber_appt')::uuid limit 1;
insert into employee_commissions(employee_id,payment_id,amount,event_key)
 values (pg_temp.v('del_barber_emp')::uuid,pg_temp.v('surv_barber_pay')::uuid,135,'sale-'||pg_temp.v('surv_barber_pay'));

-- 2 walk-in customers for batch delete test
insert into customers(id,branch_id,display_name,phone,membership_tier) values
 (pg_temp.v('del_walkin_1')::uuid,pg_temp.v('branch')::uuid,'Walkin Batch One','+8801799900011','REGULAR'),
 (pg_temp.v('del_walkin_2')::uuid,pg_temp.v('branch')::uuid,'Walkin Batch Two','+8801799900012','ELITE');
insert into loyalty_accounts(customer_id) values (pg_temp.v('del_walkin_1')::uuid),(pg_temp.v('del_walkin_2')::uuid);

-- Grant manager roles.manage temporarily to prove non-Owner is STILL blocked even with roles.manage!
insert into branch_role_permissions(branch_id,role_code,permission,enabled)
 values (pg_temp.v('branch')::uuid,'manager','roles.manage',true)
 on conflict(branch_id,role_code,permission) do update set enabled=true;

set local role authenticated;
select pg_temp.actor('del_mgr');
select ok(pg_temp.rejected($q$select salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('del_rich_cust'))),gen_random_uuid())$q$),
 'Manager cannot delete customers even with crm.manage and roles.manage');
select ok(pg_temp.rejected($q$select salon_command('staff_delete',jsonb_build_object('employee_ids',jsonb_build_array(pg_temp.v('del_barber_emp'))),gen_random_uuid())$q$),
 'Manager cannot delete staff even with staff.manage and roles.manage');

select pg_temp.actor('del_barber');
select ok(pg_temp.rejected($q$select salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('del_walkin_1'))),gen_random_uuid())$q$),
 'Barber cannot delete customers');
select ok(pg_temp.rejected($q$select salon_command('staff_delete',jsonb_build_object('employee_ids',jsonb_build_array(pg_temp.v('del_mgr_emp'))),gen_random_uuid())$q$),
 'Barber cannot delete staff');

select pg_temp.actor('alice');
select ok(pg_temp.rejected($q$select salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('del_walkin_1'))),gen_random_uuid())$q$),
 'Customer cannot delete customers');

-- Owner validation & guard checks
select pg_temp.actor('owner');
select ok(pg_temp.rejected($q$select salon_command('customers_delete','{"customer_ids":[]}'::jsonb,gen_random_uuid())$q$),
 'customers_delete rejects empty customer_ids array');
select ok(pg_temp.rejected($q$select salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('barber_orphan_cust'))),gen_random_uuid())$q$),
 'customers_delete hard-blocks deleting a customer row linked to an employee profile');
select ok(pg_temp.rejected($q$select salon_command('staff_delete','{"employee_ids":[]}'::jsonb,gen_random_uuid())$q$),
 'staff_delete rejects empty employee_ids array');
select ok(pg_temp.rejected($q$select salon_command('staff_delete',jsonb_build_object('employee_ids',jsonb_build_array(pg_temp.v('owner_emp'))),gen_random_uuid())$q$),
 'staff_delete hard-blocks Owner from deleting own account');
select ok(pg_temp.rejected($q$select salon_command('staff_delete',jsonb_build_object('employee_ids',jsonb_build_array(pg_temp.v('del_barber_emp'),pg_temp.v('del_owner2_emp'))),gen_random_uuid())$q$),
 'staff_delete hard-blocks any batch containing an Owner account atomically');

-- Owner individual customer delete (with full FK dependency graph)
insert into fixture_keys values('del_cust_single_res',
 salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('del_rich_cust'))),gen_random_uuid())::text);
select is((pg_temp.v('del_cust_single_res')::jsonb->>'deleted_count')::int,1,
 'customers_delete returns deleted_count=1 for single delete');

-- Owner batch customer delete with duplicate UUID deduplication
insert into fixture_keys values('del_cust_batch_res',
 salon_command('customers_delete',jsonb_build_object('customer_ids',jsonb_build_array(pg_temp.v('del_walkin_1'),pg_temp.v('del_walkin_2'),pg_temp.v('del_walkin_1'))),gen_random_uuid())::text);
select is((pg_temp.v('del_cust_batch_res')::jsonb->>'deleted_count')::int,2,
 'customers_delete deduplicates and deletes batch customers atomically');

reset role;
select ok(not exists(select 1 from customers where id in (pg_temp.v('del_rich_cust')::uuid,pg_temp.v('del_walkin_1')::uuid,pg_temp.v('del_walkin_2')::uuid)),
 'Deleted customers are removed from public.customers');
select ok(not exists(select 1 from profiles where id=pg_temp.v('del_cust_auth')::uuid)
 and not exists(select 1 from auth.users where id=pg_temp.v('del_cust_auth')::uuid),
 'Deleted auth-backed customer is removed from public.profiles and auth.users');
select ok((select referred_by is null from customers where id=pg_temp.v('surv_cust')::uuid),
 'Deleting a referrer clears referred_by on surviving customers instead of deleting them');
select ok(exists(select 1 from audit_logs where operation='customers_delete' and actor=pg_temp.v('owner')::uuid and record_id like '%Delete Rich Customer%'),
 'customers_delete writes an explicit audit_logs entry with metadata');

-- Owner batch staff delete (Manager + Barber) preserving historical appointments & revenue
set local role authenticated;
select pg_temp.actor('owner');
insert into fixture_keys values('del_staff_batch_res',
 salon_command('staff_delete',jsonb_build_object('employee_ids',jsonb_build_array(pg_temp.v('del_mgr_emp'),pg_temp.v('del_barber_emp'))),gen_random_uuid())::text);
select is((pg_temp.v('del_staff_batch_res')::jsonb->>'deleted_count')::int,2,
 'staff_delete deletes selected Manager and Barber atomically');

-- Verify salon_view('visits') still shows surviving customer historical visit with former stylist name
select ok(exists(
 select 1 from jsonb_array_elements(salon_view('visits',jsonb_build_object('customer_id',pg_temp.v('surv_cust')))->'visits') v
 where v->>'id'=pg_temp.v('surv_barber_appt') and v->>'stylist'='Delete Test Barber'
), 'Historical visit remains visible in salon_view(visits) with former stylist name after staff deletion');

-- Verify deleted staff member can no longer access salon_view
select pg_temp.actor('del_barber');
select ok(pg_temp.rejected($q$select salon_view('identity')$q$),
 'Deleted staff account immediately loses access to salon_view');

reset role;
select ok(not exists(select 1 from employees where id in (pg_temp.v('del_mgr_emp')::uuid,pg_temp.v('del_barber_emp')::uuid))
 and not exists(select 1 from profiles where id in (pg_temp.v('del_mgr')::uuid,pg_temp.v('del_barber')::uuid))
 and not exists(select 1 from auth.users where id in (pg_temp.v('del_mgr')::uuid,pg_temp.v('del_barber')::uuid)),
 'Deleted staff are removed from employees, profiles, and auth.users');
select ok(not exists(select 1 from customers where id=pg_temp.v('barber_orphan_cust')::uuid),
 'staff_delete cleans up orphan customer rows tied to deleted staff profile');
select ok((select employee_id is null and snapshot->>'former_stylist_name'='Delete Test Barber' from appointments where id=pg_temp.v('surv_barber_appt')::uuid)
 and exists(select 1 from payments where id=pg_temp.v('surv_barber_pay')::uuid and status='successful'),
 'staff_delete preserves historical customer appointments and payments with employee_id set to NULL');
select ok((select preferred_stylist is null from customers where id=pg_temp.v('surv_cust')::uuid),
 'staff_delete clears customers.preferred_stylist for deleted staff');
select ok(exists(select 1 from inventory_movements where note='Manager restock' and actor is null),
 'staff_delete preserves inventory_movements and sets actor to NULL');
select ok(exists(select 1 from audit_logs where operation='staff_delete' and actor=pg_temp.v('owner')::uuid and record_id like '%Delete Test Barber%'),
 'staff_delete writes an explicit audit_logs entry with staff metadata');
-- Verify refunding a historical appointment payment after stylist deletion succeeds cleanly
select ok((private.refund(pg_temp.v('surv_barber_pay')::uuid,100,'Post-staff-delete refund','refund-after-staff-del')->>'id') is not null,
 'Refunding a historical visit payment succeeds after the stylist was deleted');

select * from finish();
rollback;
