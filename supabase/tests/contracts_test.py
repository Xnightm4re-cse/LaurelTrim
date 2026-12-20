"""Offline source-contract checks. Live database behavior is covered by salon.test.sql and local_journey.py."""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = sorted((ROOT / "supabase/migrations").glob("*.sql"))
SCHEMA = "\n".join(file.read_text() for file in MIGRATIONS)
FUNCTION = re.compile(
    r"create(?:\s+or\s+replace)?\s+function\s+((?:public|private)\.\w+)\(([^)]*)\)(.*?)\bas\s+\$\$",
    re.I | re.S,
)
FUNCTION_BODY = re.compile(
    r"create(?:\s+or\s+replace)?\s+function\s+((?:public|private)\.\w+)\(([^)]*)\)(.*?)\bas\s+\$\$(.*?)\$\$",
    re.I | re.S,
)


def _arg_types(arg_list: str) -> tuple[str, ...]:
    if not arg_list.strip():
        return ()
    types = []
    for raw in arg_list.split(","):
        cleaned = re.split(r"\bdefault\b", raw.strip(), maxsplit=1, flags=re.I)[0].strip()
        parts = cleaned.split()
        # Strip optional parameter mode (IN/OUT/INOUT) and parameter name, keeping the SQL type.
        if parts and parts[0].lower() in {"in", "out", "inout"}:
            parts = parts[1:]
        types.append((parts[-1] if len(parts) > 1 else parts[0]).lower())
    return tuple(types)


def _latest_function_body(name: str) -> str:
    matches = [body for fn, _, _, body in FUNCTION_BODY.findall(SCHEMA) if fn.lower() == name.lower()]
    if not matches:
        raise AssertionError(f"Function not found: {name}")
    return matches[-1]


class ContractTests(unittest.TestCase):
    def test_all_rpc_calls_have_database_functions(self):
        sources = list((ROOT / "supabase/functions").rglob("*.ts"))
        sources += list((ROOT / "core/src/main/java").rglob("*.kt"))
        calls = {name for f in sources for name in re.findall(r'\brpc\("([a-z_]+)"', f.read_text())}
        funcs = {name.removeprefix("public.") for name, _, _ in FUNCTION.findall(SCHEMA) if name.startswith("public.")}
        self.assertFalse(calls - funcs, calls - funcs)

    def test_definers_pin_their_search_path(self):
        for file in MIGRATIONS:
            sql = file.read_text()
            for name, _, declaration in FUNCTION.findall(sql):
                if "security definer" in declaration.lower():
                    self.assertRegex(
                        declaration,
                        r"set\s+search_path\s*=\s*(?:public|pg_catalog)\s*,\s*pg_temp",
                        f"{file.name}: {name}",
                    )

    def test_new_functions_revoke_public_execute_in_their_own_migration(self):
        seen_signatures = set()
        for file in MIGRATIONS:
            sql = file.read_text()
            revoked = "\n".join(
                re.findall(r"revoke execute on function\b([^;]*?)\sfrom public,\s*anon,\s*authenticated;", sql, re.I | re.S)
            )
            for name, args, _ in FUNCTION.findall(sql):
                sig = (name.lower(), _arg_types(args))
                if sig not in seen_signatures:
                    self.assertIn(name + "(", revoked, file.name + " " + name)
                    seen_signatures.add(sig)

    def test_clients_can_only_execute_their_designated_public_rpcs(self):
        granted = set()
        for statement in SCHEMA.split(";"):
            m = re.search(r"\b(grant|revoke) execute on function\b(.*?)\b(?:to|from)\s+([^;]+)$", statement.strip(), re.I | re.S)
            if not m or "authenticated" not in m[3]:
                continue
            names = set(re.findall(r"public\.(\w+)\(", m[2]))
            if m[1].lower() == "grant":
                granted.update(names)
            else:
                granted.difference_update(names)
        self.assertEqual(granted, {"salon_view","salon_command","booking_quote","available_slots","register_device",
                                   "gateway_begin","refund_reserve","staff_authorize","staff_finish"})

    def test_every_public_table_enters_the_rls_migration(self):
        initial = MIGRATIONS[0].read_text()
        tables = set(re.findall(r"create table (\w+)\s*\(",initial))
        closed = initial.split("foreach relation in array array[",1)[1].split("]",1)[0]
        self.assertEqual(tables,set(re.findall(r"'(\w+)'",closed)))
        self.assertIn("alter table public.%I enable row level security", initial)
        self.assertIn("alter table public.salon_changes enable row level security", SCHEMA)

    def test_customer_image_access_requires_staff_permissions(self):
        body = _latest_function_body("private.image_access")
        customer_branch = body.split("if parts[1]='customer'", 1)[1]
        self.assertNotIn("not writing or", customer_branch)
        self.assertIn("if writing then return private.allowed('crm.manage',private.branch())", customer_branch)
        self.assertIn("private.allowed('crm.manage',private.branch()) or private.allowed('schedule.manage',private.branch())", customer_branch)

    def test_crm_operations_normalize_blanks_and_check_profile_duplicates(self):
        helper = _latest_function_body("private.customer_contact_exists")
        self.assertIn("left join profiles pr on pr.id=u.profile_id", helper)
        self.assertIn("private.normalize_phone(u.phone)=phone_norm", helper)
        self.assertIn("private.normalize_phone(pr.phone)=phone_norm", helper)
        ops = _latest_function_body("private.operations")
        for branch_marker in ("when 'customer_create' then", "when 'customer_edit' then", "when 'walk_in' then"):
            self.assertIn(branch_marker, ops)
        self.assertGreaterEqual(ops.count("private.customer_contact_exists("), 4)
        self.assertIn("email=case when i?'email' then email_input else email end", ops)
        self.assertIn("phone=case when i?'phone' then case when phone_norm is not null then phone_input else null end else phone end", ops)

    def test_people_view_gates_pii_and_computes_net_revenue_spending(self):
        body = _latest_function_body("public.salon_view")
        people = body.split("elsif section='people' then", 1)[1].split("elsif section='team' then", 1)[0]
        for field in ("u.birthday", "u.billing_address", "u.billing_city", "u.preferences", "l.points"):
            self.assertIn(f"case when private.allowed('crm.manage',b) then {field} end", people)
        self.assertIn("from private.revenue_events e join payments pay on pay.id=e.payment_id", people)
        self.assertIn("pay.gift_card_id is null", people)
        self.assertNotIn("sum(a.total)", people)

    def test_customers_have_audit_and_realtime_triggers(self):
        self.assertIn("create trigger audit_customers after insert or update or delete on public.customers", SCHEMA)
        self.assertIn("create trigger salon_changes after insert or update or delete on public.customers", SCHEMA)
        change_event = _latest_function_body("private.change_event")
        self.assertIn("when tg_table_name='customers' then", change_event)
        self.assertIn("perform private.invalidate_team(b,'crm.manage')", change_event)
        self.assertIn("perform private.invalidate_team(b,'schedule.manage')", change_event)

    def test_schedule_clear_enforces_management_and_appointment_guards(self):
        ops = _latest_function_body("private.operations")
        self.assertIn("when 'schedule' then", ops)
        schedule_branch = ops.split("when 'schedule' then", 1)[1].split("when 'schedule_clear' then", 1)[0]
        self.assertIn("generate_series(", schedule_branch)
        self.assertIn("interval '1 microsecond'", schedule_branch)
        self.assertIn("::timestamp", schedule_branch)
        self.assertIn("<@ tstzrange(", schedule_branch)
        self.assertIn("Move existing visits before changing this shift", schedule_branch)
        self.assertIn("when 'schedule_clear' then", ops)
        clear_branch = ops.split("when 'schedule_clear' then", 1)[1].split("when 'skill' then", 1)[0]
        self.assertIn("e:=private.manage_employee(eid);", clear_branch)
        self.assertIn("a.branch_id=b", clear_branch)
        self.assertIn("a.ends_at>now()", clear_branch)
        self.assertIn("a.status in ('pending','confirmed','checked_in','in_progress')", clear_branch)
        self.assertIn("generate_series(", clear_branch)
        self.assertIn("interval '1 microsecond'", clear_branch)
        self.assertIn("::timestamp", clear_branch)
        self.assertIn("tstzrange(", clear_branch)
        self.assertIn("Move existing visits before removing this shift", clear_branch)
        self.assertIn("delete from employee_schedules where employee_id=eid and weekday=(i->>'weekday')::int;", clear_branch)

    def test_manager_salary_privacy_in_rls_and_team_view(self):
        helper = _latest_function_body("private.can_view_compensation")
        self.assertIn("from employees e", helper)
        self.assertIn("where e.id=target_employee and e.branch_id=target_branch", helper)
        self.assertIn("private.allowed('roles.manage',e.branch_id)", helper)
        self.assertIn("e.id=private.employee()", helper)
        self.assertIn("where er.employee_id=e.id and r.privileged", helper)
        self.assertIn("create policy staff_payroll on public.employees for select to authenticated", SCHEMA)
        self.assertIn("using (private.can_view_compensation(id,branch_id))", SCHEMA)
        view_body = _latest_function_body("public.salon_view")
        team_section = view_body.split("elsif section='team' then", 1)[1].split("elsif section='payroll_roster' then", 1)[0]
        self.assertNotIn("select e.*,", team_section)
        self.assertIn("case when private.can_view_compensation(e.id,e.branch_id) then e.salary end as salary", team_section)
        self.assertIn("case when private.can_view_compensation(e.id,e.branch_id) then e.commission_pct end as commission_pct", team_section)

    def test_payroll_roster_is_finance_only_and_omits_sensitive_fields(self):
        view_body = _latest_function_body("public.salon_view")
        roster_section = view_body.split("elsif section='payroll_roster' then", 1)[1].split("elsif section='inventory' then", 1)[0]
        self.assertIn("perform private.require('finance.write',b);", roster_section)
        for sensitive in ("salary", "commission_pct", "phone", "email", "profile_id"):
            self.assertNotIn(sensitive, roster_section)
        management_kt = (ROOT / "core/src/main/java/studio/laureltrim/presentation/Management.kt").read_text()
        reports_fn = management_kt.split("@Composable fun Reports()", 1)[1].split("@Composable private fun Chart(", 1)[0]
        self.assertIn('Remote("payroll_roster")', reports_fn)
        self.assertNotIn('Remote("team")', reports_fn)

    def test_crm_contact_dedup_covers_profile_signup_and_auth_sync(self):
        account_body = _latest_function_body("private.account")
        self.assertIn("private.customer_contact_exists(b,phone_input,null,c)", account_body)
        self.assertIn("stylist_input:=nullif(trim(i->>'preferred_stylist'),'')", account_body)
        self.assertNotIn("(i->>'preferred_stylist')::uuid", account_body)
        signup_body = _latest_function_body("private.signup")
        self.assertIn("private.customer_contact_exists(b,phone_input,email_input,null)", signup_body)
        sync_body = _latest_function_body("private.sync_auth_contact")
        self.assertIn("private.customer_contact_exists(b,phone_input,null,c)", sync_body)
        self.assertIn("private.customer_contact_exists(b,null,email_input,c)", sync_body)

    def test_refunds_payment_id_index_exists(self):
        self.assertIn("create index if not exists refunds_payment_id_idx on public.refunds(payment_id)", SCHEMA)

    def test_checked_in_cancel_requires_schedule_manage_and_identity_exposes_staff_photo(self):
        booking_body = _latest_function_body("private.change_booking")
        self.assertIn("if a.status='checked_in' and target='cancelled' then", booking_body)
        self.assertIn("perform private.require('schedule.manage',b.id);", booking_body)
        self.assertIn("a.status='checked_in' and target in ('in_progress','cancelled')", booking_body)
        self.assertIn("a.status='in_progress' and target='completed'", booking_body)
        view_body = _latest_function_body("public.salon_view")
        identity_section = view_body.split("if section='identity' then", 1)[1].split("elsif section='catalog' then", 1)[0]
        self.assertIn("'photo_path',e.photo_path", identity_section)

    def test_owner_only_delete_operations_and_guards(self):
        helper = _latest_function_body("private.require_owner")
        self.assertIn("er.role_code='owner'", helper)
        self.assertIn("errcode='42501'", helper)
        ops = _latest_function_body("private.operations")
        self.assertIn("when 'customers_delete' then", ops)
        self.assertIn("when 'staff_delete' then", ops)
        cust_branch = ops.split("when 'customers_delete' then", 1)[1].split("when 'staff_delete' then", 1)[0]
        self.assertIn("perform private.require_owner(b);", cust_branch)
        self.assertIn("Staff accounts cannot be deleted from Customer CRM", cust_branch)
        self.assertIn("'customers_delete'", cust_branch)
        staff_branch = ops.split("when 'staff_delete' then", 1)[1].split("when 'staff_edit' then", 1)[0]
        self.assertIn("private.require_owner(b)", staff_branch)
        self.assertIn("You cannot delete your own account", staff_branch)
        self.assertIn("Owner accounts cannot be deleted", staff_branch)
        self.assertIn("set employee_id=null", staff_branch)
        self.assertIn("'staff_delete'", staff_branch)

    def test_both_apps_reference_the_same_library_and_distinct_packages(self):
        for folder, target in [("app","customer"),("apps/management","management")]:
            gradle = (ROOT / folder / "build.gradle.kts").read_text()
            self.assertIn('implementation(project(":core"))', gradle)
            self.assertIn('applicationId = "studio.laureltrim.' + target + '"',gradle)
            manifest = (ROOT / folder / "src/main/AndroidManifest.xml").read_text()
            self.assertIn('android:allowBackup="false"',manifest)
            self.assertIn('android:usesCleartextTraffic="false"',manifest)


if __name__ == "__main__":
    unittest.main()
