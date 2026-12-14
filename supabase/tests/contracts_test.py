"""Offline source-contract checks. Live database behavior is covered by salon.test.sql and local_journey.py."""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = sorted((ROOT / "supabase/migrations").glob("*.sql"))
SCHEMA = "\n".join(file.read_text() for file in MIGRATIONS)
FUNCTION = re.compile(r"create function ((?:public|private)\.\w+)\(([^)]*)\)(.*?)\bas \$\$", re.I | re.S)


class ContractTests(unittest.TestCase):
    def test_all_rpc_calls_have_database_functions(self):
        sources = list((ROOT / "supabase/functions").rglob("*.ts"))
        sources += list((ROOT / "core/src/main/java").rglob("*.kt"))
        calls = {name for f in sources for name in re.findall(r'\brpc\("([a-z_]+)"', f.read_text())}
        funcs = {name.removeprefix("public.") for name, _, _ in FUNCTION.findall(SCHEMA) if name.startswith("public.")}
        self.assertFalse(calls - funcs, calls - funcs)

    def test_definers_pin_their_search_path(self):
        for name, _, declaration in FUNCTION.findall(SCHEMA):
            if "security definer" in declaration:
                self.assertRegex(declaration, r"set search_path=(?:public|pg_catalog),pg_temp", name)

    def test_new_functions_revoke_public_execute_in_their_own_migration(self):
        for file in MIGRATIONS:
            sql = file.read_text()
            revoked = "\n".join(re.findall(r"revoke execute on function\b([^;]*?)\sfrom public,\s*anon,\s*authenticated;", sql, re.I | re.S))
            for name, _, _ in FUNCTION.findall(sql):
                self.assertIn(name + "(", revoked, file.name + " " + name)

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
