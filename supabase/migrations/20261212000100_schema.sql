create schema if not exists private;
revoke all on schema private from public;
create schema if not exists extensions;
create extension if not exists btree_gist with schema extensions;
set search_path = public, extensions, pg_catalog;

create table branches (
 id uuid primary key default gen_random_uuid(), slug text not null unique, name text not null,
 timezone text not null default 'Asia/Dhaka', currency text not null default 'BDT' check (currency ~ '^[A-Z]{3}$'),
 slot_minutes int not null default 15 check (slot_minutes between 5 and 60),
 booking_days int not null default 30 check (booking_days between 1 and 365),
 referral_points int not null default 0 check (referral_points >= 0),
 birthday_points int not null default 0 check (birthday_points >= 0)
);
insert into branches(slug,name) values('flagship','Laurel & Trim');
create table profiles (
 id uuid primary key references auth.users on delete cascade, full_name text not null check (length(full_name) between 1 and 120),
 phone text, email text, photo_path text, created_at timestamptz not null default now()
);
create table customers (
 id uuid primary key default gen_random_uuid(), profile_id uuid unique references profiles, branch_id uuid not null references branches,
 display_name text not null, billing_address text, billing_city text, billing_country text, birthday date, gender text, preferences text not null default '', preferred_stylist uuid,
 card_number uuid not null unique default gen_random_uuid(), referral_code text not null unique default upper(substr(replace(gen_random_uuid()::text,'-',''),1,16)),
 referred_by uuid references customers, created_at timestamptz not null default now(), check (referred_by <> id)
);
create table roles (code text primary key, title text not null, privileged boolean not null default false);
create table permissions (code text primary key);
create table role_permissions (role_code text references roles, permission text references permissions, primary key(role_code,permission));
create table branch_role_permissions(branch_id uuid references branches,role_code text references roles,permission text references permissions,enabled boolean not null,
 primary key(branch_id,role_code,permission));
create sequence employee_code_seq;
create table employees (
 id uuid primary key default gen_random_uuid(), profile_id uuid not null unique references profiles, branch_id uuid not null references branches,
 employee_code text not null unique default ('LT-' || nextval('employee_code_seq')::text),
 display_name text not null, designation text not null, joined date not null default current_date,
 salary numeric(14,2) not null default 0 check (salary >= 0), commission_pct numeric(5,2) not null default 0 check(commission_pct between 0 and 100),
 active boolean not null default true, photo_path text, created_at timestamptz not null default now()
);
alter table customers add foreign key(preferred_stylist) references employees;
create table employee_roles (employee_id uuid references employees, role_code text references roles, primary key(employee_id,role_code));
create table skills (id uuid primary key default gen_random_uuid(), name text not null unique);
create table employee_skills (employee_id uuid references employees, skill_id uuid references skills, primary key(employee_id,skill_id));
create table employee_schedules (id uuid primary key default gen_random_uuid(), employee_id uuid not null references employees,
 weekday int not null check(weekday between 1 and 7), opens time not null, closes time not null, check(opens<closes), unique(employee_id,weekday,opens));
create table employee_attendance (id uuid primary key default gen_random_uuid(), employee_id uuid not null references employees,
 clock_in timestamptz not null default now(), clock_out timestamptz, check(clock_out >= clock_in));
alter table employee_attendance add exclude using gist(employee_id with =,tstzrange(clock_in,clock_out,'[)') with &&);
create unique index attendance_one_open on employee_attendance(employee_id) where clock_out is null;
create table leave_requests (id uuid primary key default gen_random_uuid(), employee_id uuid not null references employees,
 starts date not null, ends date not null, reason text not null, status text not null default 'pending' check(status in ('pending','approved','declined')),
 created_at timestamptz not null default now(), check(ends>=starts));
create table service_categories(id uuid primary key default gen_random_uuid(), name text not null unique);
insert into service_categories(name) values ('Haircut'),('Hair Styling'),('Beard Grooming'),('Shaving'),('Hair Treatment'),('Facial'),('Hair Coloring'),('Spa and Relaxation'),('Premium Grooming Packages');
create table services (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches,
 category_id uuid not null references service_categories, name text not null, description text not null default '',
 price numeric(14,2) not null check(price>=0), minutes int not null check(minutes between 5 and 720), discountable boolean not null default true,
 active boolean not null default true, featured boolean not null default false, photo_path text, created_at timestamptz not null default now());
create table service_skills (service_id uuid references services, skill_id uuid references skills, primary key(service_id,skill_id));
create table memberships(code text primary key check(code in ('REGULAR','PREMIUM','ELITE')), name text not null);
insert into memberships values ('REGULAR','Regular'),('PREMIUM','Premium'),('ELITE','Elite');
alter table services add column minimum_tier text not null default 'REGULAR' references memberships;
create table membership_plans (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, tier text not null references memberships,
 months int not null check(months in (1,3,12)), price numeric(14,2) not null check(price>=0), active boolean not null default true, unique(branch_id,tier,months));
create table membership_benefits (branch_id uuid references branches, tier text references memberships, description text not null default '',
 discount_pct numeric(5,2) not null default 0 check(discount_pct between 0 and 100),
 points_per_unit numeric(8,4) not null default 0 check(points_per_unit>=0),
 priority_days int not null default 0 check(priority_days between 0 and 365),
 complimentary_service uuid references services, complimentary_count int not null default 0 check(complimentary_count>=0),
 primary key(branch_id,tier));
insert into membership_benefits(branch_id,tier) select b.id,m.code from branches b cross join memberships m;
create table subscriptions (id uuid primary key default gen_random_uuid(), customer_id uuid not null references customers, plan_id uuid not null references membership_plans,
 status text not null default 'pending' check(status in ('active','expired','cancelled','pending')), starts_at timestamptz, expires_at timestamptz,
 auto_renew boolean not null default false, terms jsonb not null, parent_id uuid references subscriptions, created_at timestamptz not null default now(),
 check(expires_at>starts_at));
create unique index active_subscription on subscriptions(customer_id) where status='active';
create unique index pending_subscription on subscriptions(customer_id) where status='pending';
create index subscription_expiry on subscriptions(expires_at) where status='active';
create table promo_codes (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, code text not null check(code=upper(code)),
 description text not null default '', discount_pct numeric(5,2) not null check(discount_pct between 0 and 100),
 starts_at timestamptz not null, ends_at timestamptz not null, max_uses int check(max_uses>0), tier text references memberships,
 active boolean not null default true, unique(branch_id,code), check(ends_at>starts_at));
create table appointments (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches,
 customer_id uuid not null references customers, employee_id uuid not null references employees,
 starts_at timestamptz not null, ends_at timestamptz not null, check(ends_at>starts_at),
 status text not null default 'confirmed' check(status in ('pending','confirmed','checked_in','in_progress','completed','cancelled','no_show')),
 snapshot jsonb not null, total numeric(14,2) not null check(total>=0), promo_id uuid references promo_codes,
 subscription_id uuid references subscriptions, acknowledged boolean not null default false, notes text not null default '',
 created_at timestamptz not null default now(),
 exclude using gist (employee_id with =, tstzrange(starts_at,ends_at,'[)') with &&) where(status not in ('cancelled','no_show')),
 exclude using gist (customer_id with =, tstzrange(starts_at,ends_at,'[)') with &&) where(status not in ('cancelled','no_show'))
);
create index appointments_branch_time on appointments(branch_id,starts_at);
create index appointments_customer_time on appointments(customer_id,starts_at desc);
create table appointment_services (id uuid primary key default gen_random_uuid(), appointment_id uuid not null references appointments,
 service_id uuid not null references services, name text not null, list_price numeric(14,2) not null, minutes int not null, unique(appointment_id,service_id));
create table loyalty_accounts (customer_id uuid primary key references customers, points int not null default 0);
create table gift_cards (id uuid primary key default gen_random_uuid(), customer_id uuid not null references customers, branch_id uuid not null references branches,
 code uuid not null unique default gen_random_uuid(), face_value numeric(14,2) not null check(face_value>0),
 balance numeric(14,2) not null default 0 check(balance>=0 and balance<=face_value), active boolean not null default false);
create table payments (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, customer_id uuid not null references customers,
 appointment_id uuid unique references appointments, subscription_id uuid unique references subscriptions, gift_card_id uuid unique references gift_cards,
 amount numeric(14,2) not null check(amount>=0), currency text not null,
 method text check(method in ('cash','card','online','bkash','nagad','gift_card','complimentary')), status text not null default 'pending'
 check(status in ('pending','successful','failed','refunded','partially_refunded')), provider_ref text unique, bank_ref text,
 paid_at timestamptz, created_at timestamptz not null default now(), check(num_nonnulls(appointment_id,subscription_id,gift_card_id)=1));
create index payments_posted on payments(branch_id,paid_at);
create table refunds (id uuid primary key default gen_random_uuid(), payment_id uuid not null references payments, amount numeric(14,2) not null check(amount>0),
 reason text not null, provider_ref text unique, created_at timestamptz not null default now());
create table subscription_transactions (payment_id uuid primary key references payments, subscription_id uuid not null references subscriptions, created_at timestamptz not null default now());
create table loyalty_transactions (id uuid primary key default gen_random_uuid(), customer_id uuid not null references customers,
 points int not null, reason text not null, event_key text not null unique, created_at timestamptz not null default now());
create table employee_commissions (id uuid primary key default gen_random_uuid(), employee_id uuid not null references employees, payment_id uuid not null references payments,
 amount numeric(14,2) not null, event_key text unique not null, created_at timestamptz not null default now());
create table salary_records (id uuid primary key default gen_random_uuid(), employee_id uuid not null references employees,
 amount numeric(14,2) not null check(amount>=0), period date not null, paid_on date not null default current_date, unique(employee_id,period));
create table expenses (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, label text not null,
 amount numeric(14,2) not null check(amount>0), spent_on date not null default current_date);
create table suppliers (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, name text not null, contact text, unique(branch_id,name));
create table products (id uuid primary key default gen_random_uuid(), branch_id uuid not null references branches, sku text not null,
 name text not null, category text, purchase_price numeric(14,2) not null check(purchase_price>=0), selling_price numeric(14,2) not null check(selling_price>=0),
 quantity numeric(12,2) not null default 0 check(quantity>=0), minimum numeric(12,2) not null default 0 check(minimum>=0),
 supplier_id uuid references suppliers, expires date, unique(branch_id,sku));
create table inventory_movements (id uuid primary key default gen_random_uuid(), product_id uuid not null references products,
 kind text not null check(kind in ('purchase','usage','adjustment')), delta numeric(12,2) not null check(delta<>0),
 unit_cost numeric(14,2) not null, note text not null, actor uuid references profiles, created_at timestamptz not null default now());
create table rewards(id uuid primary key default gen_random_uuid(),branch_id uuid not null references branches,name text not null,
 points int not null check(points>0),active boolean not null default true,unique(branch_id,name));
create table reward_vouchers(id uuid primary key default gen_random_uuid(),reward_id uuid not null references rewards,customer_id uuid not null references customers,
 name text not null,points int not null check(points>0),code uuid not null unique default gen_random_uuid(),used boolean not null default false,created_at timestamptz not null default now());
create table reviews (id uuid primary key default gen_random_uuid(), appointment_id uuid not null unique references appointments,
 customer_id uuid not null references customers, rating int not null check(rating between 1 and 5), comment text not null, created_at timestamptz not null default now());
create table favorite_services(customer_id uuid references customers, service_id uuid references services, primary key(customer_id,service_id));
create table favorite_stylists(customer_id uuid references customers, employee_id uuid references employees, primary key(customer_id,employee_id));
create table support_tickets(id uuid primary key default gen_random_uuid(), customer_id uuid not null references customers, message text not null,
 response text, created_at timestamptz not null default now());
create table notification_preferences (profile_id uuid primary key references profiles, bookings boolean not null default true,
 membership boolean not null default true, offers boolean not null default false, operations boolean not null default true, rewards boolean not null default true);
create table notifications(id uuid primary key default gen_random_uuid(), profile_id uuid not null references profiles, topic text not null,
 title text not null, body text not null, event_key text not null, read_at timestamptz, created_at timestamptz not null default now(), unique(profile_id,event_key));
create index notifications_inbox on notifications(profile_id,created_at desc);
create table private.devices(token text primary key, profile_id uuid not null references profiles, updated_at timestamptz not null default now());
create table private.outbox(notification_id uuid references notifications, token text references private.devices on delete cascade, attempts int not null default 0,
 available_at timestamptz not null default now(), delivered_at timestamptz, primary key(notification_id,token));
create table private.commands(actor uuid not null, request_id uuid not null, action text not null, input jsonb not null, result jsonb not null,
 created_at timestamptz not null default now(), primary key(actor,request_id));
create table private.login_limits(bucket text primary key, window_at timestamptz not null, attempts int not null);
create table audit_logs(id bigint generated always as identity primary key, actor uuid, operation text not null, record_id text, branch_id uuid,
 created_at timestamptz not null default now());
create index attendance_employee on employee_attendance(employee_id,clock_in desc);
create index leave_employee_dates on leave_requests(employee_id,starts,ends);
create index payments_customer on payments(customer_id,created_at desc);
create index movement_product on inventory_movements(product_id,created_at desc);
create index commissions_employee on employee_commissions(employee_id,created_at desc);

insert into roles values ('owner','Owner',true),('manager','Manager',true),('senior_stylist','Senior Stylist',false),
 ('junior_stylist','Junior Stylist',false),('barber','Barber',false),('hair_specialist','Hair Specialist',false),
 ('receptionist','Receptionist',false),('cashier','Cashier',false),('inventory','Inventory Staff',false);
insert into permissions values ('schedule.manage'),('service.perform'),('crm.manage'),('staff.manage'),('catalog.manage'),
 ('plans.manage'),('cash.collect'),('refund.manage'),('stock.manage'),('finance.read'),('finance.write'),('attendance.manage'),('salary.self'),('roles.manage');
insert into role_permissions select 'owner',code from permissions;
insert into role_permissions select 'manager',code from permissions where code<>'roles.manage';
insert into role_permissions values ('senior_stylist','service.perform'),('junior_stylist','service.perform'),('barber','service.perform'),
 ('hair_specialist','service.perform'),('receptionist','schedule.manage'),('cashier','cash.collect'),('inventory','stock.manage');

-- Close new relations in the same migration that creates them.
do $$ declare relation text; begin
 foreach relation in array array['branches','profiles','customers','roles','permissions','role_permissions','branch_role_permissions','employees','employee_roles','skills','employee_skills','employee_schedules','employee_attendance','leave_requests','service_categories','services','service_skills','memberships','membership_plans','membership_benefits','subscriptions','promo_codes','appointments','appointment_services','loyalty_accounts','gift_cards','payments','refunds','subscription_transactions','loyalty_transactions','employee_commissions','salary_records','expenses','suppliers','products','inventory_movements','rewards','reward_vouchers','reviews','favorite_services','favorite_stylists','support_tickets','notification_preferences','notifications','audit_logs'] loop
  execute format('alter table public.%I enable row level security',relation);
  execute format('revoke all on table public.%I from public, anon, authenticated',relation);
  execute format('grant all on table public.%I to service_role',relation);
 end loop;
end $$;
revoke all on sequence employee_code_seq,audit_logs_id_seq from public,anon,authenticated;
grant usage,select on sequence employee_code_seq,audit_logs_id_seq to service_role;
