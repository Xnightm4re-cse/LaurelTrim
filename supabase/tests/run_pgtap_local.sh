#!/usr/bin/env bash
set -euo pipefail

# Docker-free local PostgreSQL 17 migration & pgTAP test runner for Laurel & Trim.
# Spins up an ephemeral PostgreSQL 17 cluster in /tmp, loads a minimal Supabase
# compatibility shim, replays all ordered migrations, runs supabase/tests/salon.test.sql,
# and cleans up completely on exit.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
MIGRATIONS_DIR="$ROOT_DIR/supabase/migrations"
TEST_FILE="$ROOT_DIR/supabase/tests/salon.test.sql"
PG_BIN="/usr/lib/postgresql/17/bin"
PGTAP_CONTROL="/usr/share/postgresql/17/extension/pgtap.control"
PGPORT="${PGPORT:-55432}"

print_install_help() {
  cat >&2 <<'EOF'

Required PostgreSQL 17 binaries or pgTAP extension were not found on this host.
Install native PostgreSQL 17 + pgTAP from the official PostgreSQL (PGDG) repository on Ubuntu:

  sudo apt-get update
  sudo apt-get install -y curl ca-certificates gnupg lsb-release
  sudo install -d /usr/share/postgresql-common/pgdg
  sudo curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc \
    https://www.postgresql.org/media/keys/ACCC4CF8.asc
  CODENAME="$(lsb_release -cs)"
  echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt ${CODENAME}-pgdg main" \
    | sudo tee /etc/apt/sources.list.d/pgdg.list >/dev/null
  sudo apt-get update
  sudo apt-get install -y postgresql-17 postgresql-17-pgtap

(If your Ubuntu codename does not yet have a PGDG suite, replace ${CODENAME}-pgdg with noble-pgdg.)
Then re-run:
  ./supabase/tests/run_pgtap_local.sh
EOF
}

missing=0
for tool in initdb pg_ctl psql; do
  if [[ ! -x "$PG_BIN/$tool" ]]; then
    echo "ERROR: Missing $PG_BIN/$tool" >&2
    missing=1
  fi
done
if [[ ! -f "$PGTAP_CONTROL" ]]; then
  echo "ERROR: Missing pgTAP extension control file ($PGTAP_CONTROL)" >&2
  missing=1
fi
if [[ "$missing" -ne 0 ]]; then
  print_install_help
  exit 1
fi

if [[ ! -d "$MIGRATIONS_DIR" ]] || [[ ! -f "$TEST_FILE" ]]; then
  echo "ERROR: Expected $MIGRATIONS_DIR and $TEST_FILE" >&2
  exit 1
fi

PGDATA="$(mktemp -d /tmp/laureltrim_pg17.XXXXXX)"
TAP_OUT="$PGDATA/salon.tap.out"
PG_LOG="$PGDATA/postgres.log"

cleanup() {
  local exit_code=$?
  if [[ -f "$PGDATA/postmaster.pid" ]]; then
    "$PG_BIN/pg_ctl" -D "$PGDATA" -m immediate stop >/dev/null 2>&1 || true
  fi
  rm -rf "$PGDATA"
  exit "$exit_code"
}
trap cleanup EXIT INT TERM

# Pick an unused local TCP port starting at PGPORT if ss/python3 is available
if command -v python3 >/dev/null 2>&1; then
  PGPORT="$(python3 - "$PGPORT" <<'PY'
import socket, sys
start = int(sys.argv[1])
for port in range(start, start + 100):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        if s.connect_ex(("127.0.0.1", port)) != 0:
            print(port)
            sys.exit(0)
sys.exit(1)
PY
)"
fi

echo "==> Initializing ephemeral PostgreSQL 17 cluster in $PGDATA (port $PGPORT)"
if ! "$PG_BIN/initdb" -D "$PGDATA" --auth=trust --username=postgres --encoding=UTF8 --locale=C.UTF-8 >/dev/null 2>&1; then
  "$PG_BIN/initdb" -D "$PGDATA" --auth=trust --username=postgres --encoding=UTF8 --no-locale >/dev/null
fi

"$PG_BIN/pg_ctl" -D "$PGDATA" \
  -o "-p $PGPORT -k $PGDATA -c listen_addresses=127.0.0.1 -c timezone=UTC" \
  -l "$PG_LOG" start >/dev/null

PSQL=("$PG_BIN/psql" -h "$PGDATA" -p "$PGPORT" -U postgres -d postgres -v ON_ERROR_STOP=1 -X -q)

echo "==> Loading minimal Supabase compatibility shim (roles, extensions, auth, storage)"
"${PSQL[@]}" <<'SQL'
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'anon') then
    create role anon nologin noinherit;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'authenticated') then
    create role authenticated nologin noinherit;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'service_role') then
    create role service_role nologin noinherit bypassrls;
  end if;
end $$;

create schema if not exists extensions;
create schema if not exists auth;
create schema if not exists storage;

grant usage on schema public to anon, authenticated, service_role;
grant usage on schema extensions to public, anon, authenticated, service_role;
grant usage on schema auth to authenticated, service_role;
grant usage on schema storage to authenticated, service_role;

create extension if not exists btree_gist with schema extensions;
create extension if not exists pgtap with schema extensions;

alter database postgres set search_path = public, extensions, pg_catalog;

create table if not exists auth.users (
  id uuid primary key default gen_random_uuid(),
  email text,
  phone text,
  raw_user_meta_data jsonb not null default '{}'::jsonb,
  raw_app_meta_data jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create or replace function auth.uid() returns uuid language sql stable as $$
  select nullif(
    coalesce(
      nullif(current_setting('request.jwt.claim.sub', true), ''),
      (nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'sub')
    ),
    ''
  )::uuid
$$;
grant execute on function auth.uid() to public, anon, authenticated, service_role;

create table if not exists storage.buckets (
  id text primary key,
  name text not null,
  public boolean not null default false,
  file_size_limit bigint,
  allowed_mime_types text[]
);

create table if not exists storage.objects (
  id uuid primary key default gen_random_uuid(),
  bucket_id text references storage.buckets(id),
  name text not null,
  owner uuid,
  created_at timestamptz not null default now()
);
alter table storage.objects enable row level security;
SQL

echo "==> Replaying migrations in lexical order"
mapfile -t migrations < <(LC_ALL=C find "$MIGRATIONS_DIR" -maxdepth 1 -type f -name '*.sql' | sort)
if [[ "${#migrations[@]}" -eq 0 ]]; then
  echo "ERROR: No migration files found in $MIGRATIONS_DIR" >&2
  exit 1
fi

for migration in "${migrations[@]}"; do
  echo "    applying $(basename "$migration")"
  "${PSQL[@]}" -f "$migration"
done
echo "==> Applied ${#migrations[@]} migrations cleanly."

echo "==> Running pgTAP suite: $TEST_FILE"
"$PG_BIN/psql" -h "$PGDATA" -p "$PGPORT" -U postgres -d postgres \
  -v ON_ERROR_STOP=1 -X -P pager=off -t -A -f "$TEST_FILE" | tee "$TAP_OUT"

ok_count="$(grep -Ec '^ok[[:space:]]+[0-9]+' "$TAP_OUT" || true)"
not_ok_count="$(grep -Ec '^[[:space:]]*not ok\b' "$TAP_OUT" || true)"

echo "==> pgTAP summary: ${ok_count} ok, ${not_ok_count} not ok"
if [[ "$not_ok_count" -ne 0 ]] || [[ "$ok_count" -eq 0 ]]; then
  echo "ERROR: pgTAP suite failed (${not_ok_count} failures, ${ok_count} passes)." >&2
  exit 1
fi

echo "==> SUCCESS: All ${#migrations[@]} migrations and ${ok_count} pgTAP assertions passed on PostgreSQL 17."
