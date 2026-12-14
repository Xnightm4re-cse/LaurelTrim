# Laurel & Trim Management — Flagship Launch Runbook (5-Day / 7-Phone Rollout)

**Target App:** `:LaurelTrimManagement` (`studio.laureltrim.management`, Android API 26–37)  
**Supabase Project:** `otyqjwmeeuhjzowbhnbm` (Remote PostgreSQL `17.12.0.002`)  
**Rollout Scope:** 1 flagship branch (`Asia/Dhaka`, `BDT`), 7 staff Android devices (1 Owner `LT-1`, 1 Manager, 5 Employees)

> **Post-Launch Phase 3B Deferrals (Intentionally Disabled for Launch):**  
> Online SSLCommerz checkout (`checkout` / `payment-callback` Edge Functions) and Firebase FCM push notifications / scheduled worker (`dispatch` Edge Function, `FIREBASE_*` keys, and `pg_cron` in `supabase/admin/schedule.sql`) remain **disabled** until merchant and Firebase credentials are provisioned. `Push.initialize` is a safe no-op when `FIREBASE_*` BuildConfig fields are blank, and in-salon payments operate via cash/desk workflows.

---

## Step 1 — Push Local `main` to a Private Git Remote Backup

Ensure all verified local changes are committed on `main` and backed up to a **private** remote repository before touching the hosted database:

```bash
cd "$HOME/AndroidStudioProjects/LaurelTrim"
git status
# Commit verified changes locally if working tree has pending Track A/A2 edits
git remote -v
# If no private remote is configured yet:
git remote add origin <PRIVATE_GIT_REMOTE_URL>
git push -u origin main
```

Verify that `.gitignore` keeps `local.properties`, `*.jks`, `*.keystore`, `*.dump`, and `.env` untracked (`git status --ignored`).

---

## Step 2 — Run Full Local PostgreSQL 17 Migration & pgTAP Suite (Docker-Free)

All 18 migrations (`20261212000100` through `20261216000000`) and all **102 pgTAP assertions** in `supabase/tests/salon.test.sql` must pass locally on PostgreSQL 17 before pushing to `otyqjwmeeuhjzowbhnbm`.

If `/usr/lib/postgresql/17/bin` or `postgresql-17-pgtap` is not installed yet on Ubuntu, run the one-time PGDG install printed by the script:

```bash
./supabase/tests/run_pgtap_local.sh
```

Also re-run the offline contract and provider checks:

```bash
python3 supabase/tests/contracts_test.py
node --test supabase/tests/provider.test.mjs
```

**Gate:** Do not proceed until `run_pgtap_local.sh` exits `0` with `102 ok, 0 not ok`, `contracts_test.py` passes `16/16`, and `provider.test.mjs` passes `11/11`.

---

## Step 3 — Back Up Remote Database (`otyqjwmeeuhjzowbhnbm`)

Take a full pre-push snapshot of the hosted database before applying any migration:

1. **Supabase Dashboard backup:** Open Project `otyqjwmeeuhjzowbhnbm` → **Database → Backups** and trigger/verify a fresh snapshot (or record the latest PITR timestamp).
2. **Local logical dump (stored outside the repo):**

```bash
mkdir -p "$HOME/backups/laureltrim"
export REMOTE_DB_URL="postgresql://postgres.<ref>:<DB_PASSWORD>@<POOLER_OR_DIRECT_HOST>:5432/postgres?sslmode=require"
pg_dump --format=custom --no-owner --no-privileges \
  --file="$HOME/backups/laureltrim/otyqjwmeeuhjzowbhnbm_pre_launch_$(date +%Y%m%d_%H%M%S).dump" \
  "$REMOTE_DB_URL"
ls -lh "$HOME/backups/laureltrim/"
```

---

## Step 4 — Dry-Run and Push the 6 Pending Migrations to `otyqjwmeeuhjzowbhnbm`

Pending migrations to be applied on top of the 12 remote baseline migrations (`000100`–`001200`):
1. `20261213000000_fix_booking_availability.sql`
2. `20261215000000_fix_booking_customer_guards.sql`
3. `20261215000100_harden_crm_and_security.sql`
4. `20261215000200_employee_schedule_clear.sql`
5. `20261215000300_phase1_security_remediation.sql`
6. `20261216000000_track_a_launch_ops.sql`

Use the cached Supabase CLI v3.6.0 (or `npx supabase`) from the project root:

```bash
SUPABASE_CLI="$HOME/.npm/_npx/aa8e5c70f9d8d161/node_modules/@supabase/cli-linux-x64/bin/supabase"
cd "$HOME/AndroidStudioProjects/LaurelTrim"

# 1. Inspect local vs remote migration state
"$SUPABASE_CLI" migration list

# 2. Dry-run first (read-only verification of the exact 6 pending migrations)
"$SUPABASE_CLI" db push --remote --dry-run

# 3. Apply migrations to otyqjwmeeuhjzowbhnbm
"$SUPABASE_CLI" db push --remote

# 4. Confirm all 18 migrations show applied on both Local and Remote
"$SUPABASE_CLI" migration list
```

---

## Step 5 — Disable Public Signup & Verify the `staff` Edge Function

1. **Hosted Auth (`enable_signup = false`):**
   - In Supabase Dashboard for `otyqjwmeeuhjzowbhnbm` → **Authentication → Providers → Email** (and **Sign In / Up** settings):
     - Disable **Allow new users to sign up** (`enable_signup = false`), matching `supabase/config.toml`.
     - Confirm **Minimum password length** is set to **10**.
   - *(Optional via CLI after reviewing diffs: `"$SUPABASE_CLI" config push`.)*
2. **Verify `staff` Edge Function:**
   - Confirm `staff` is deployed with `verify_jwt = false` (matches `supabase/config.toml`) and holds `SUPABASE_URL`, `SUPABASE_ANON_KEY`, and `SUPABASE_SERVICE_ROLE_KEY` secrets.
   - Smoke-test Employee ID sign-in (`LT-1`) from the app or via a quick HTTPS check against `/functions/v1/staff` and confirm invalid credentials return a clean error and trigger rate limiting after repeated failures.

---

## Step 6 — Generate Production Release Keystore & Build Signed Release APK

**Never store the production keystore or passwords inside the Git repository.**

1. **Generate the production keystore outside the repo and back it up offline:**

```bash
mkdir -p "$HOME/.local/share/laureltrim-keys"
chmod 700 "$HOME/.local/share/laureltrim-keys"

/home/xnightmare/android-studio/jbr/bin/keytool -genkeypair -v \
  -keystore "$HOME/.local/share/laureltrim-keys/laureltrim-release.jks" \
  -storetype PKCS12 \
  -alias laureltrim-release \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Laurel & Trim Management, OU=Operations, O=Laurel & Trim, L=Dhaka, S=Dhaka, C=BD"

chmod 600 "$HOME/.local/share/laureltrim-keys/laureltrim-release.jks"
```

Immediately copy `laureltrim-release.jks` + its password/alias into an encrypted password manager / offline USB backup. Losing this key prevents in-place APK upgrades on staff phones.

2. **Build the R8-minified, resource-shrunk, signed release APK:**

Provide production Supabase publishable/anon credentials (`LAUREL_RELEASE_SUPABASE_URL`, `LAUREL_RELEASE_SUPABASE_KEY`) and signing credentials via environment variables (or untracked `local.properties`):

```bash
cd "$HOME/AndroidStudioProjects/LaurelTrim"
export JAVA_HOME="$HOME/android-studio/jbr"
export LAUREL_RELEASE_SUPABASE_URL="https://otyqjwmeeuhjzowbhnbm.supabase.co"
export LAUREL_RELEASE_SUPABASE_KEY="<PUBLISHABLE_OR_ANON_KEY>"
export LAUREL_RELEASE_STORE_FILE="$HOME/.local/share/laureltrim-keys/laureltrim-release.jks"
export LAUREL_RELEASE_STORE_PASSWORD="<STORE_PASSWORD>"
export LAUREL_RELEASE_KEY_ALIAS="laureltrim-release"
export LAUREL_RELEASE_KEY_PASSWORD="<KEY_PASSWORD>"

./gradlew :core:testDebugUnitTest :LaurelTrimManagement:assembleRelease

# Verify APK signature & size
"$HOME/Android/Sdk/build-tools/36.0.0/apksigner" verify --verbose \
  apps/management/build/outputs/apk/release/LaurelTrimManagement-release.apk
ls -lh apps/management/build/outputs/apk/release/LaurelTrimManagement-release.apk
```

---

## Step 7 — Acceptance Smoke-Test on Owner Phone (Samsung SM-A505F) Before 7-Phone Rollout

Install the signed release APK on the Owner's Samsung SM-A505F first:

```bash
adb install -r apps/management/build/outputs/apk/release/LaurelTrimManagement-release.apk
```

Verify **every item** below before installing on the remaining 6 staff devices:

- [ ] **Auth & Role Isolation:**
  - Owner (`LT-1`) sign-in succeeds in both **Light** and **Dark** modes; logo and inputs have clear contrast.
  - Manager login sees regular staff salary/commission in Team Directory, **cannot** see Owner or other Manager salary/commission.
  - Regular Employee login sees only Today / Calendar (assigned) / My Shift / Inbox / Account; cannot open Team or Financial Reports.
  - Verify external public signup is rejected on hosted Supabase Auth.
- [ ] **Zero 60-Second Refresh Flicker:**
  - Leave Calendar and Today open for >90 seconds; confirm zero full-screen loading flashes and no dropped screen data when toggling airplane mode briefly.
- [ ] **Booking, Customer Creation & `checked_in` → `cancelled`:**
  - Open Booking → `"Add New Customer"` (`customer_create`) → verify customer list refreshes immediately and the newly created customer is auto-selected with name & phone.
  - Book an appointment, check it in (`confirmed` → `checked_in`), then tap `"Cancel checked-in visit"` as Owner/Manager → confirm modal appears, appointment moves to `cancelled`, and the stylist's slot becomes immediately available again.
  - Verify a regular Employee without `schedule.manage` does **not** see/cannot execute cancel on a `checked_in` visit.
- [ ] **Samsung Camera Photo Compression (`HEIC/HEIF` & >5 MB):**
  - Upload a full-resolution Samsung camera photo to a Customer profile (`People`) and a Staff profile (`Team`).
  - Confirm `"Compressing photo…"` → `"Uploading photo…"` feedback appears and the signed JPEG loads cleanly on both the directory card and the staff Account screen.
- [ ] **Inventory & Weekly Schedules:**
  - Record decimal `usage` and `adjustment` stock movements on Samsung Keyboard without needing a minus key.
  - Add/edit a weekly shift via `TimePickerDialog` and remove an unused weekday shift (`schedule_clear`); verify removing a shift with an active visit is blocked.
- [ ] **Inbox Badge & Staff Account Polish:**
  - Confirm unread Inbox count badge appears in the top bar and decrements after marking a notification as read.
  - Open **Account** and verify staff photo, Employee ID (`LT-*`), role, and branch name render cleanly.
  - Test **Change password** (`< 10` chars blocked, mismatch blocked, valid `>= 10` char update succeeds and works on re-login).

Once all checks pass on the SM-A505F, distribute and install the exact same signed `LaurelTrimManagement-release.apk` on the remaining 6 staff phones and onboard each employee's `LT-*` account + weekly shifts.

---

## Step 8 — Post-Launch Phase 3B Backlog (Deferred)

- Configure SSLCommerz live/sandbox merchant credentials and deploy `checkout` + `payment-callback` Edge Functions if online payments are later enabled.
- Provision Firebase project credentials (`FIREBASE_MANAGEMENT_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_API_KEY`, `FIREBASE_SENDER_ID`, `FIREBASE_SERVICE_ACCOUNT_JSON`), deploy `dispatch`, and enable 5-minute `pg_cron` via `supabase/admin/schedule.sql`.
- Retire legacy `:app`/`:LaurelTrimCustomer` module and remove unused customer-only routes/`zxing` dependency from `:core` once single-app operations are stable.
