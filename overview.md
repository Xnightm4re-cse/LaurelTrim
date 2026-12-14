# Laurel & Trim Management — Project Overview & Current Stage

**Last updated:** 15 December 2026  
**Repository:** `~/AndroidStudioProjects/LaurelTrim` (local Git initialized on `main`; baseline checkpoint `d137548`)  
**Current Stage:** **Phase 0 Local Stabilization Complete — Awaiting Local Commit, Disposable PostgreSQL Verification, and Approved Remote Sync**  
**Deployment Readiness:** **NOT YET DEPLOYMENT-READY** (4 pending local-only SQL migrations have not been tested against PostgreSQL or pushed to remote; launch/release configuration remains open).

---

## 1. Project Identity & Business Model

Laurel & Trim Management is a **single native Android management application** backed by Supabase for real salon operations (not a separate customer-facing app).

- **Application ID:** `studio.laureltrim.management` (Gradle module `:LaurelTrimManagement`, source in `apps/management/`)
- **Shared Library:** `:core` (`core/` — domain rules, repositories, encrypted session vault, Realtime, push, ViewModel, Navigation Compose, and all UI screens)
- **Legacy Module Present:** `:app` / `:LaurelTrimCustomer` (`app/`, `studio.laureltrim.customer`) still exists in the workspace alongside shared customer routes inside `:core`
- **Tech Stack:** Kotlin 2.2.10, Jetpack Compose (BOM `2026.02.01`), Navigation Compose 2.9.7, Hilt 2.59.2, KSP 2.3.6, Gradle 9.6.0, AGP 9.4.1, Android API 26–37, Supabase PostgreSQL (remote Postgres 17.12), Supabase Auth, Supabase Storage (`salon-images`), Supabase Realtime (`salon_changes`), Supabase Edge Functions (Deno/TypeScript)
- **Initial Rollout Scope:** 1 flagship branch (`Asia/Dhaka`, `BDT`) with multi-branch-oriented schema; 7 staff accounts (1 Owner, 1 Manager, 5 Employees), each on their own Android device

---

## 2. Current Project Stage (Where We Stand Right Now)

| Milestone | Status | Summary |
|---|---|---|
| **Baseline App & Backend** | Complete | Core salon management app, 12 initial migrations (`000100`–`001200`), 4 Edge Functions, owner bootstrap (`LT-1`), verified owner login on Samsung SM-A505F. |
| **Phase 0 — Step 1: Safe Workspace** | **Complete** | `alon_staff` inspected and removed (after approval), `.gitignore` hardened for secrets/dumps/build/IDE artifacts, local Git initialized with clean baseline checkpoint `d137548`. |
| **Phase 0 — Step 2: Booking Workflow** | **Complete (Local)** | Fixed `NULL`-customer guards in `private.quote`, `public.booking_quote`, `public.available_slots`, `private.change_booking`, and `Appointments` domain layer; added searchable/paginated customer picker (>50 customers) and walk-in phone field in `Booking.kt`. |
| **Phase 0 — Step 3: Security & CRM SQL** | **Complete (Local)** | Hardened `private.image_access` customer photo read/write rules, gated CRM PII behind `crm.manage`, fixed `total_spending` to use net `private.revenue_events`, hardened `customer_create`/`customer_edit`/`walk_in` with blank→`NULL` normalization and profile-aware dedup, added `customers` audit + Realtime triggers, fixed `contracts_test.py` regex for `CREATE OR REPLACE FUNCTION`. |
| **Phase 0 — Step 4: Critical Android Fixes** | **Complete (Local)** | Fixed Light Mode login contrast (`App.kt`), fixed Samsung Keyboard inventory usage/adjustment decimal input (`SalonRules.stockDelta` + `StockMovementAction`), added Team Directory weekly schedule display + `TimePickerDialog` + `schedule_clear` shift removal, wired phone/email validation into CRM forms, fixed `EntryScreenTest.kt` assertions. |
| **Phase 0 — Step 5: Verification & Audit** | **Complete (Local)** | Resolved `:LaurelTrimManagement` `concurrent-futures` `androidTest` conflict via test-only Gradle alignment; built debug APK & management `androidTest` APK; ran 29 JVM unit tests, 11 contract tests, 11 provider tests, and 3 on-device Compose `LayoutTest` checks. **Blocked locally:** disposable PostgreSQL/pgTAP suite (no Docker/Supabase CLI/Postgres server on host) and `EntryScreenTest` live run (AVD disk space error; physical Owner phone kept untouched). |
| **Phase 1–3 Development & Launch** | **Pending** | Operational desk gaps (memberships, non-cash desk POS, multi-service booking), live DB verification, remote deployment, auth hardening, push/cron setup, release signing. |

---

## 3. Architecture & Directory Overview

```text
LaurelTrim/
├── apps/management/          :LaurelTrimManagement — Management app shell (studio.laureltrim.management)
├── app/                      :app / :LaurelTrimCustomer — Legacy customer app shell (studio.laureltrim.customer)
├── core/                     :core — Shared library
│   ├── contract/             SalonWorkspace, ChangeSignal, ApiError, JSON helpers
│   ├── domain/               SalonRules, Appointments, BookingGateway, Session
│   ├── data/                 SalonRepository, BookingModule, Vault (AES-GCM Keystore), LiveUpdates, Push/FCM
│   └── presentation/         SalonViewModel, App (Auth + NavHost), Booking, Management, Wallet, Design
├── supabase/
│   ├── migrations/           16 ordered SQL migrations (12 applied remotely, 4 local-only)
│   ├── functions/            staff, checkout, payment-callback, dispatch + _shared helpers
│   ├── admin/                bootstrap-owner.sql, schedule.sql (pg_cron)
│   └── tests/                contracts_test.py, salon.test.sql (pgTAP), local_journey.py, provider.test.mjs, edge.test.mjs
└── docs/                     ARCHITECTURE.md, PROGRESS.md
```

**Core Architectural Principles:**
- PostgreSQL owns all authorization (`private.allowed`, `private.require`), branch isolation (`private.branch`), appointment overlap exclusion (GiST constraints + advisory locks), price snapshots, financial ledgers, and command idempotency (`private.commands`).
- All 45+ `public` tables have RLS enabled and direct DML revoked from `public`, `anon`, and `authenticated`; all client mutations go through `public.salon_command(...)`.
- Android stores auth sessions encrypted in DataStore via Android Keystore (`AES/GCM/NoPadding`), enforces `allowBackup="false"` and `usesCleartextTraffic="false"`, and blocks `service_role`/`sb_secret_` keys at build time.

---

## 4. Implemented Features (Code Verified)

- **Role-Based Auth & RBAC:** Employee ID (`LT-*`) sign-in via `staff` Edge Function with IP/employee rate limiting; 9 roles, 14 permissions, branch-level permission overrides (`branch_role_permissions`), owner-only privilege protection.
- **Team Directory & Schedules:** Idempotent employee creation (`LT-N` code generation), profile/salary/commission edits, activation/deactivation checks, role & skill assignment, weekly schedule display, `TimePickerDialog` shift setup, safe weekday shift removal (`schedule_clear`), team photo uploads.
- **Customer CRM:** Search by name/phone/email/ID/card, tier & inactivity filtering, add/edit profiles with phone/email validation, customer photo uploads, net spending & visit metrics, booking history navigation.
- **Booking & Salon Calendar:** Service catalog management, stylist skill/schedule/leave qualification, general availability browsing (`NULL` customer for `schedule.manage`), searchable & paginated customer picker (>50 customers), walk-in creation with phone, server-side quotes with membership/promo validation, reschedule/reassign, visit lifecycle (`pending` → `confirmed` → `checked_in` → `in_progress` → `completed` / `cancelled` / `no_show`), service notes & acknowledgement.
- **Attendance & Leave:** Clock in/out (one open shift enforced), manager attendance corrections, leave request & approval (blocks approval over booked visits), monthly commission & completed service counters.
- **Inventory & Suppliers:** Supplier management, product SKU catalog, transactional stock movements (`purchase`, `usage`, `adjustment`) with Samsung-keyboard-friendly positive decimal input + live balance preview and low-stock alerts.
- **Cash Payments, Refunds & Reports:** Cash collection, proportional commission & loyalty posting/reversals, cash/gift/online refund workflows, PDF invoice/receipt export, day/week/month/year P&L and operational charts, expense & salary entry.
- **Inbox, Support & Realtime:** Preference-aware notifications, support ticket replies, customer reviews, WebSocket `salon_changes` invalidations, FCM outbox worker (`dispatch`).

---

## 5. Database Migration Status (Remote vs Local)

> **CRITICAL:** Local and remote schemas are **NOT synchronized**. No migrations have been pushed during Phase 0.

- **Previously applied to remote (reported at handover):**
  - `20261212000100_schema.sql` through `20261212001200_crm.sql` (12 migrations)
- **Pending local-only migrations (4 files — NOT tested on live Postgres, NOT pushed):**
  1. `supabase/migrations/20261213000000_fix_booking_availability.sql` — NULL-customer slot availability support for `schedule.manage`.
  2. `supabase/migrations/20261215000000_fix_booking_customer_guards.sql` — Explicit non-NULL customer guards on `private.quote`, `public.booking_quote`, `private.change_booking`, and reschedule `public.available_slots`.
  3. `supabase/migrations/20261215000100_harden_crm_and_security.sql` — Hardened `private.image_access` (`customer/*` read/write), CRM PII gating & net `revenue_events` spending in `salon_view('people')`, blank→`NULL` normalization & profile-aware dedup in `customer_create`/`customer_edit`/`walk_in`, and `customers` audit + Realtime triggers.
  4. `supabase/migrations/20261215000200_employee_schedule_clear.sql` — Safe weekday shift removal (`schedule_clear`) with upcoming-visit guard and `employee_schedules` Realtime invalidation.

---

## 6. Uncommitted Phase 0 Local Changes

All Phase 0 edits (Steps 2–5) are currently uncommitted in the local Git working tree on top of baseline commit `d137548`:

- **15 modified files:**
  - `apps/management/build.gradle.kts`
  - `apps/management/src/androidTest/java/studio/laureltrim/management/EntryScreenTest.kt`
  - `core/src/androidTest/java/studio/laureltrim/presentation/LayoutTest.kt`
  - `core/src/main/java/studio/laureltrim/domain/Appointments.kt`
  - `core/src/main/java/studio/laureltrim/domain/Salon.kt`
  - `core/src/main/java/studio/laureltrim/presentation/App.kt`
  - `core/src/main/java/studio/laureltrim/presentation/Booking.kt`
  - `core/src/main/java/studio/laureltrim/presentation/Design.kt`
  - `core/src/main/java/studio/laureltrim/presentation/Management.kt`
  - `core/src/main/java/studio/laureltrim/presentation/SalonViewModel.kt`
  - `core/src/test/java/studio/laureltrim/domain/AppointmentsTest.kt`
  - `core/src/test/java/studio/laureltrim/domain/CustomerCrmTest.kt`
  - `core/src/test/java/studio/laureltrim/domain/SalonRulesTest.kt`
  - `supabase/tests/contracts_test.py`
  - `supabase/tests/salon.test.sql`
- **3 new local-only SQL migrations:** `20261215000000`, `20261215000100`, `20261215000200`
- **1 authorized deletion:** `alon_staff` (still ignored in `.gitignore`)

---

## 7. Automated Verification Status

### Verified Locally (Passing)
| Check | Scope | Result |
|---|---|---|
| `:core:testDebugUnitTest` | `AppointmentsTest` (15), `CustomerCrmTest` (3), `SalonRulesTest` (11) | **29 passed, 0 failed, 0 skipped** |
| `:LaurelTrimManagement:assembleDebug` | Full Management debug APK compilation & packaging | **BUILD SUCCESSFUL** |
| `:LaurelTrimManagement:assembleDebugAndroidTest` | Management instrumentation APK with test-only `concurrent-futures` alignment | **BUILD SUCCESSFUL** |
| `:core:connectedDebugAndroidTest` | `LayoutTest` (Light, Dark, Tablet) on physical Samsung SM-A505F (Android 14) | **3 passed, 0 failed, 0 skipped** |
| `supabase/tests/contracts_test.py` | SQL security, search_path, grants/revokes, CRM/PII/image/schedule contracts across all 16 migrations | **11 passed, 0 failed** |
| `supabase/tests/provider.test.mjs` | SSLCommerz payload & minor-unit verification | **11 passed, 0 failed** |

### Not Yet Executed (Blocked Locally)
| Check | Blocker |
|---|---|
| `supabase/tests/salon.test.sql` (pgTAP, ~60 assertions) | No Docker, Supabase CLI, or PostgreSQL server installed on this host (only `psql` client). |
| `supabase/tests/local_journey.py` (E2E auth + booking race) | Same — requires local Supabase stack (`supabase start` + `supabase functions serve`). |
| `supabase/tests/edge.test.mjs` (15 Edge handler tests) | Native Node 22.22.1 lacks built-in TS stripping; Deno not installed. |
| `:LaurelTrimManagement:connectedDebugAndroidTest` (`EntryScreenTest`) | Local AVD failed with insufficient disk space; Owner's physical Samsung SM-A505F session was intentionally not disturbed. |

---

## 8. Known Gaps, Operational Risks & Technical Debt

### Operational Gaps for Single-App Salon Operations (Phase 1 Scope)
1. **Staff-Initiated Memberships, Gift Cards & Rewards:** `plan_buy`, `plan_cancel`, `gift_buy`, `gift_redeem`, and `reward_redeem` currently only accept `private.customer()`, so staff cannot sell/manage customer memberships or gift cards from the Management app.
2. **In-Salon Non-Cash POS Tenders:** Only `'cash'` can be recorded at the desk (`card`/`bkash`/`nagad` are currently locked to online SSLCommerz checkout).
3. **Multi-Service Appointments:** Booking supports only one `service_id` per appointment despite the `appointment_services` child table.
4. **Expense & Payroll Ledgers:** Expenses and salary records can be inserted, but there is no itemized history view or edit/void flow; `Reports` salary form also queries `Remote("team")` which requires `staff.manage` in addition to `finance.write`.
5. **Visit Cancellation After Check-In:** `checked_in` appointments cannot transition to `cancelled` if a guest leaves before service starts.
6. **Camera Photo Handling:** No client-side image resize/JPEG conversion for >5 MB or HEIC/HEIF Samsung camera photos.

### Security & Configuration Items Open Before Go-Live
- **Public Auth Signup:** `supabase/config.toml` has `enable_signup = true` — disable public email signups on remote Supabase Auth before launch so external users cannot self-register into `flagship`.
- **Postgres Major Version Drift:** `supabase/config.toml` specifies `major_version = 15` while remote Postgres is `17.12.0.002`.
- **Edge Functions, Vault & Cron:** Verify/deploy `dispatch` (and `checkout`/`payment-callback` if online payments are used), configure `DISPATCH_SECRET`, `FIREBASE_SERVICE_ACCOUNT_JSON`, Vault secrets, and `pg_cron` (`supabase/admin/schedule.sql`) only with explicit approval.
- **Release Signing & R8:** `LAUREL_RELEASE_*` keys, Firebase config, signing keystore, and release R8 keep rules for `:LaurelTrimManagement` are not yet configured.

### Technical Debt
- 60-second fallback timer in `LiveUpdates.kt` wipes ViewModel cache and triggers visible loading flashes every minute.
- Untyped `JSONObject` data passing across UI/ViewModel/Repository; dual HTTP stacks (`HttpURLConnection` + `OkHttpClient`).
- Legacy `:app` / `:LaurelTrimCustomer` module and customer UI routes remain bundled in `:core`.
- `docs/PROGRESS.md` is partially stale relative to Phase 0 changes.

---

## 9. Prioritized Roadmap From Here

### Immediate Gate (Finish Phase 0 Safely)
1. Review and commit the Phase 0 working tree locally on `main`.
2. Run all 16 migrations + `salon.test.sql` + `local_journey.py` on a **disposable local PostgreSQL/Supabase stack** (once Docker + Supabase CLI or local Postgres is available).
3. Run `EntryScreenTest` on a signed-out emulator/test device (after freeing disk space for the AVD) and perform manual SM-A505F acceptance checks (Light/Dark login, Samsung keyboard stock usage, Team schedules + time picker, CRM validation).
4. With explicit approval: push the 4 verified migrations to remote Supabase, disable public Auth signup, and verify Owner/Manager/Employee live flows.

### Phase 1 — Core Daily Salon Operations
1. Staff-initiated customer membership enrollment/upgrade/cancellation, gift card sales/redemption, and loyalty reward redemption from Customer Profile / Desk.
2. In-salon non-cash POS payment recording (Card POS, bKash, Nagad with optional reference note), payment filters, and improved branded PDF receipts (local timezone, readable IDs).
3. Multi-service appointment booking and allowing `checked_in` → `cancelled` with `schedule.manage`.
4. Client-side photo resize/JPEG compression before upload + fixing `Add New Customer` navigation flow.

### Phase 2 — Management Visibility, Reliability & Testing
1. Eliminate 60s cache-wipe UI flicker (silent stale-while-revalidate refresh), show unread Inbox badge, and improve staff Account screen (Employee ID, role, branch, staff photo, self password change).
2. Add itemized Expense & Salary Payment history/edit views, fix `Reports` `finance.write`-only salary dropdown, add employee skill removal, and add Owner Audit Log viewer.
3. Add `SalonViewModel` & `SalonRepository` unit tests (with MockWebServer) and expand on-device instrumentation coverage.

### Phase 3 — Production Release & Multi-Branch Scaling
1. Configure Firebase push notifications (`studio.laureltrim.management`), `dispatch` Edge Function, Vault secrets, and 5-minute `pg_cron` schedule.
2. Configure release signing, R8 minification/keep rules, and decide whether to retire/remove the legacy `:LaurelTrimCustomer` module.
3. Introduce multi-branch owner switching, branch settings UI, and remove `'flagship'` hardcoding.
