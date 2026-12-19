-- ============================================================================
-- Laurel & Trim — Production Clean-Start Wipe Script
-- File: supabase/admin/clean_start_production.sql
--
-- Compatible with both Supabase Dashboard SQL Editor and `psql -v ON_ERROR_STOP=1`.
--
-- PURPOSE:
--   Wipe ALL test operational data AND all test catalog/inventory data so the
--   shop can enter its final production price list, suppliers, stock, staff,
--   and customers from a spotless database.
--
-- PRESERVED (never deleted):
--   - supabase_migrations history, schema, functions, triggers, indexes, views, RLS policies
--   - flagship branch (`Asia/Dhaka`, `BDT`)
--   - RBAC tables: `roles`, `permissions`, `role_permissions`, `branch_role_permissions`
--   - Baseline lookup/reference rows:
--       * `public.memberships` (`REGULAR`, `PREMIUM`, `ELITE`)
--       * `public.membership_benefits` for `flagship` (with `complimentary_service` cleared)
--       * 9 baseline `public.service_categories`
--   - Owner account (`LT-1` / `owner@laureltrim.com`) in `auth.users`, `public.profiles`,
--     `public.employees`, `public.employee_roles`, and `public.notification_preferences`
--
-- WIPED (in strict FK-safe order):
--   - `private.*`: outbox, devices, gateway_refund_requests, gateway_attempts,
--     redemptions, commands (idempotency log), login_limits
--   - Financials & loyalty: refunds, subscription_transactions, employee_commissions,
--     payments, reviews, appointment_services, appointments, loyalty_transactions,
--     reward_vouchers, rewards, loyalty_accounts, gift_cards, subscriptions,
--     membership_plans, promo_codes, expenses, salary_records
--   - CRM & messaging: support_tickets, favorite_services, favorite_stylists,
--     notifications, ALL customers (including walk-ins & any staff/owner test customer rows)
--   - Catalog & inventory: inventory_movements, products, suppliers,
--     service_skills, employee_skills, skills, services, custom service_categories
--   - Staff ops & non-Owner accounts: employee_attendance, leave_requests,
--     employee_schedules, non-Owner employee_roles / employees / notification_preferences /
--     profiles / auth.users
--   - Audit & realtime queues (cleared last): `public.audit_logs` (seq reset),
--     `public.salon_changes`
--   - Sequence reset: `public.employee_code_seq` set to 1 (is_called = true) so the
--     next staff member created receives `LT-2`.
--
-- STORAGE NOTE (IMPORTANT):
--   Do NOT delete rows from `storage.objects` directly in SQL — Supabase Storage
--   tracks backing files in object storage separately from Postgres rows.
--   To clear test photos from the `salon-images` bucket, open the Supabase Dashboard:
--     Storage -> salon-images -> select test folders (`customer/`, `service/`, `team/`,
--     `profile/`) or click "Empty bucket" and delete them there.
--   If the Owner account had a test `photo_path`, clear or re-upload it via Account.
-- ============================================================================

BEGIN;

DO $$
DECLARE
  v_branch_id    uuid;
  v_owner_uid    uuid;
  v_owner_emp_id uuid;
  v_owner_count  int;
  v_tier_count   int;
  v_ben_count    int;
BEGIN
  -- 1. Safety guard: verify flagship branch exists
  SELECT id
    INTO v_branch_id
    FROM public.branches
   WHERE slug = 'flagship'
   FOR UPDATE;

  IF v_branch_id IS NULL THEN
    RAISE EXCEPTION 'ABORT: Flagship branch (slug = ''flagship'') not found. No data was modified.';
  END IF;

  -- 2. Safety guard: verify exactly ONE active Owner LT-1 (owner@laureltrim.com) exists
  --    across auth.users, public.profiles, public.employees, and public.employee_roles
  SELECT count(*)
    INTO v_owner_count
    FROM auth.users u
    JOIN public.profiles p ON p.id = u.id
    JOIN public.employees e ON e.profile_id = p.id
    JOIN public.employee_roles er ON er.employee_id = e.id AND er.role_code = 'owner'
   WHERE lower(trim(coalesce(u.email, ''))) = 'owner@laureltrim.com'
     AND upper(trim(e.employee_code)) = 'LT-1'
     AND e.branch_id = v_branch_id
     AND e.active = true;

  IF v_owner_count <> 1 THEN
    RAISE EXCEPTION 'ABORT: Expected exactly 1 active Owner (LT-1 / owner@laureltrim.com) on flagship branch, found %. No data was modified.', v_owner_count;
  END IF;

  SELECT u.id, e.id
    INTO STRICT v_owner_uid, v_owner_emp_id
    FROM auth.users u
    JOIN public.profiles p ON p.id = u.id
    JOIN public.employees e ON e.profile_id = p.id
    JOIN public.employee_roles er ON er.employee_id = e.id AND er.role_code = 'owner'
   WHERE lower(trim(coalesce(u.email, ''))) = 'owner@laureltrim.com'
     AND upper(trim(e.employee_code)) = 'LT-1'
     AND e.branch_id = v_branch_id
     AND e.active = true;

  -- 3. Safety guard: verify baseline membership lookup tables exist
  SELECT count(*) INTO v_tier_count FROM public.memberships WHERE code IN ('REGULAR', 'PREMIUM', 'ELITE');
  SELECT count(*) INTO v_ben_count  FROM public.membership_benefits WHERE branch_id = v_branch_id AND tier IN ('REGULAR', 'PREMIUM', 'ELITE');
  IF v_tier_count <> 3 OR v_ben_count <> 3 THEN
    RAISE EXCEPTION 'ABORT: Baseline memberships (% of 3) or flagship membership_benefits (% of 3) missing. No data was modified.', v_tier_count, v_ben_count;
  END IF;

  -- 4. Clear private operational/push/gateway/idempotency tables
  DELETE FROM private.outbox;
  DELETE FROM private.devices;
  DELETE FROM private.gateway_refund_requests;
  DELETE FROM private.gateway_attempts;
  DELETE FROM private.redemptions;
  DELETE FROM private.commands;
  DELETE FROM private.login_limits;

  -- 5. Clear financial, booking, and loyalty records (children before parents)
  DELETE FROM public.refunds;
  DELETE FROM public.subscription_transactions;
  DELETE FROM public.employee_commissions;
  DELETE FROM public.payments;

  DELETE FROM public.reviews;
  DELETE FROM public.appointment_services;
  DELETE FROM public.appointments;

  DELETE FROM public.loyalty_transactions;
  DELETE FROM public.reward_vouchers;
  DELETE FROM public.rewards;
  DELETE FROM public.loyalty_accounts;
  DELETE FROM public.gift_cards;

  -- Break self-referencing renewal chain on subscriptions before deleting
  UPDATE public.subscriptions SET parent_id = NULL WHERE parent_id IS NOT NULL;
  DELETE FROM public.subscriptions;

  DELETE FROM public.membership_plans;
  DELETE FROM public.promo_codes;

  -- 6. Clear CRM interactions, favorites, notifications, expenses, and payroll records
  DELETE FROM public.support_tickets;
  DELETE FROM public.favorite_services;
  DELETE FROM public.favorite_stylists;
  DELETE FROM public.notifications;
  DELETE FROM public.expenses;
  DELETE FROM public.salary_records;

  -- 7. Clear ALL customers (walk-ins, CRM customers, and any test customer rows on staff/Owner)
  UPDATE public.customers SET referred_by = NULL WHERE referred_by IS NOT NULL;
  DELETE FROM public.customers;

  -- 8. Clear ALL test inventory & catalog records
  DELETE FROM public.inventory_movements;
  DELETE FROM public.products;
  DELETE FROM public.suppliers;

  -- Release complimentary_service FK before wiping services (preserve tier benefit rows)
  UPDATE public.membership_benefits
     SET complimentary_service = NULL,
         complimentary_count = 0
   WHERE complimentary_service IS NOT NULL;

  DELETE FROM public.service_skills;
  DELETE FROM public.employee_skills;
  DELETE FROM public.skills;
  DELETE FROM public.services;

  -- Remove any custom categories while keeping the 9 baseline seeded categories
  DELETE FROM public.service_categories
   WHERE name NOT IN (
     'Haircut',
     'Hair Styling',
     'Beard Grooming',
     'Shaving',
     'Hair Treatment',
     'Facial',
     'Hair Coloring',
     'Spa and Relaxation',
     'Premium Grooming Packages'
   );

  -- 9. Clear ALL attendance, leave, schedules, and non-Owner staff accounts
  DELETE FROM public.employee_attendance;
  DELETE FROM public.leave_requests;
  DELETE FROM public.employee_schedules;

  DELETE FROM public.employee_roles WHERE employee_id <> v_owner_emp_id;
  DELETE FROM public.employees WHERE id <> v_owner_emp_id;
  DELETE FROM public.notification_preferences WHERE profile_id <> v_owner_uid;
  DELETE FROM public.profiles WHERE id <> v_owner_uid;
  DELETE FROM auth.users WHERE id <> v_owner_uid;

  -- Ensure Owner retains notification preferences and salon_staff metadata flag
  INSERT INTO public.notification_preferences (profile_id)
  VALUES (v_owner_uid)
  ON CONFLICT (profile_id) DO NOTHING;

  UPDATE auth.users
     SET raw_app_meta_data = coalesce(raw_app_meta_data, '{}'::jsonb) || '{"salon_staff":true}'::jsonb
   WHERE id = v_owner_uid
     AND coalesce(raw_app_meta_data->>'salon_staff', 'false') <> 'true';

  -- 10. Reset employee_code_seq so the next staff member created receives LT-2
  PERFORM setval('public.employee_code_seq', 1, true);

  -- 11. Clear audit logs and realtime invalidation queue LAST (removes rows emitted by wipe triggers)
  DELETE FROM public.audit_logs;
  PERFORM setval(pg_get_serial_sequence('public.audit_logs', 'id'), 1, false);
  DELETE FROM public.salon_changes;
END $$;

COMMIT;

-- ============================================================================
-- Read-only post-wipe verification (expected counts shown in `expected` column)
-- ============================================================================
SELECT tbl, actual, expected, (actual = expected) AS ok
FROM (VALUES
  ('services',                    (SELECT count(*) FROM public.services),                    0),
  ('service_skills',              (SELECT count(*) FROM public.service_skills),              0),
  ('skills',                      (SELECT count(*) FROM public.skills),                      0),
  ('employee_skills',             (SELECT count(*) FROM public.employee_skills),             0),
  ('products',                    (SELECT count(*) FROM public.products),                    0),
  ('suppliers',                   (SELECT count(*) FROM public.suppliers),                   0),
  ('inventory_movements',         (SELECT count(*) FROM public.inventory_movements),         0),
  ('appointments',                (SELECT count(*) FROM public.appointments),                0),
  ('appointment_services',        (SELECT count(*) FROM public.appointment_services),        0),
  ('reviews',                     (SELECT count(*) FROM public.reviews),                     0),
  ('customers',                   (SELECT count(*) FROM public.customers),                   0),
  ('loyalty_accounts',            (SELECT count(*) FROM public.loyalty_accounts),            0),
  ('loyalty_transactions',        (SELECT count(*) FROM public.loyalty_transactions),        0),
  ('payments',                    (SELECT count(*) FROM public.payments),                    0),
  ('refunds',                     (SELECT count(*) FROM public.refunds),                     0),
  ('employee_commissions',        (SELECT count(*) FROM public.employee_commissions),        0),
  ('subscriptions',               (SELECT count(*) FROM public.subscriptions),               0),
  ('subscription_transactions',   (SELECT count(*) FROM public.subscription_transactions),   0),
  ('membership_plans',            (SELECT count(*) FROM public.membership_plans),            0),
  ('promo_codes',                 (SELECT count(*) FROM public.promo_codes),                 0),
  ('gift_cards',                  (SELECT count(*) FROM public.gift_cards),                  0),
  ('rewards',                     (SELECT count(*) FROM public.rewards),                     0),
  ('reward_vouchers',             (SELECT count(*) FROM public.reward_vouchers),             0),
  ('expenses',                    (SELECT count(*) FROM public.expenses),                    0),
  ('salary_records',              (SELECT count(*) FROM public.salary_records),              0),
  ('support_tickets',             (SELECT count(*) FROM public.support_tickets),             0),
  ('notifications',               (SELECT count(*) FROM public.notifications),               0),
  ('employee_attendance',         (SELECT count(*) FROM public.employee_attendance),         0),
  ('leave_requests',              (SELECT count(*) FROM public.leave_requests),              0),
  ('employee_schedules',          (SELECT count(*) FROM public.employee_schedules),          0),
  ('audit_logs',                  (SELECT count(*) FROM public.audit_logs),                  0),
  ('salon_changes',               (SELECT count(*) FROM public.salon_changes),               0),
  ('private.commands',            (SELECT count(*) FROM private.commands),                   0),
  ('private.devices',             (SELECT count(*) FROM private.devices),                    0),
  ('private.outbox',              (SELECT count(*) FROM private.outbox),                     0),
  ('private.gateway_attempts',    (SELECT count(*) FROM private.gateway_attempts),           0),
  ('private.gateway_refund_reqs', (SELECT count(*) FROM private.gateway_refund_requests),    0),
  ('private.redemptions',         (SELECT count(*) FROM private.redemptions),                0),
  ('private.login_limits',        (SELECT count(*) FROM private.login_limits),               0),
  ('non_owner_employees',         (SELECT count(*) FROM public.employees WHERE upper(employee_code) <> 'LT-1'), 0),
  ('non_owner_profiles',          (SELECT count(*) FROM public.profiles WHERE lower(coalesce(email,'')) <> 'owner@laureltrim.com'), 0),
  ('non_owner_auth_users',        (SELECT count(*) FROM auth.users WHERE lower(coalesce(email,'')) <> 'owner@laureltrim.com'), 0),
  ('owner_employees_LT1',         (SELECT count(*) FROM public.employees e JOIN public.employee_roles er ON er.employee_id = e.id WHERE upper(e.employee_code) = 'LT-1' AND e.active AND er.role_code = 'owner'), 1),
  ('flagship_branch',             (SELECT count(*) FROM public.branches WHERE slug = 'flagship'), 1),
  ('memberships_baseline',        (SELECT count(*) FROM public.memberships),                 3),
  ('membership_benefits_base',    (SELECT count(*) FROM public.membership_benefits),         3),
  ('service_categories_baseline', (SELECT count(*) FROM public.service_categories),          9),
  ('roles_baseline',              (SELECT count(*) FROM public.roles),                       9),
  ('permissions_baseline',        (SELECT count(*) FROM public.permissions),                14)
) AS v(tbl, actual, expected);

-- Confirm preserved Owner LT-1 identity, role, branch, and next employee code sequence state
SELECT e.employee_code,
       e.display_name,
       e.active,
       u.email,
       b.slug AS branch,
       er.role_code,
       (SELECT count(*) FROM public.role_permissions rp WHERE rp.role_code = er.role_code) AS role_permission_count,
       (SELECT last_value FROM public.employee_code_seq) AS employee_code_seq_last_value,
       (SELECT is_called FROM public.employee_code_seq) AS employee_code_seq_is_called
  FROM public.employees e
  JOIN auth.users u ON u.id = e.profile_id
  JOIN public.branches b ON b.id = e.branch_id
  JOIN public.employee_roles er ON er.employee_id = e.id
 ORDER BY e.employee_code;
