-- psql variables owner_id and owner_name identify a newly provisioned Auth user.
\set ON_ERROR_STOP on
begin;
select set_config('salon.bootstrap_id', :'owner_id', true);
select set_config('salon.bootstrap_name', :'owner_name', true);
do $$
declare account uuid:=current_setting('salon.bootstrap_id')::uuid; display text:=nullif(trim(current_setting('salon.bootstrap_name')),'');
 b uuid; employee uuid; customer uuid;
begin
 select id into strict b from public.branches where slug='flagship' for update;
 perform 1 from auth.users where id=account for update;
 perform private.must(found and display is not null,'Create the Auth user first and supply their name');
 select e.id into employee from public.employees e join public.employee_roles r on r.employee_id=e.id
 where e.branch_id=b and r.role_code='owner';
 if employee is not null then
  perform private.must(exists(select from public.employees where id=employee and profile_id=account),'This branch already has an owner');
  return;
 end if;
 select id into customer from public.customers where profile_id=account for update;
 if customer is not null then
  perform private.must(not exists(select from public.appointments where customer_id=customer)
    and not exists(select from public.loyalty_transactions where customer_id=customer)
    and not exists(select from public.payments where customer_id=customer),'Use a newly created Auth account');
  delete from public.loyalty_accounts where customer_id=customer;
  delete from public.customers where id=customer;
 end if;
 update auth.users set raw_app_meta_data=coalesce(raw_app_meta_data,'{}')||'{"salon_staff":true}'::jsonb where id=account;
 update public.profiles set full_name=display where id=account;
 insert into public.employees(profile_id,branch_id,display_name,designation) values(account,b,display,'Owner') returning id into employee;
 insert into public.employee_roles values(employee,'owner');
end $$;
select employee_code from public.employees where profile_id=current_setting('salon.bootstrap_id')::uuid;
commit;
