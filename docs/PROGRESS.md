# Development and verification record

The workspace contains both Android application sources, eighteen ordered database migrations, four Supabase Edge Function entry points, deployment scripts and test suites. The original project contained the generated Compose greeting. Its Gradle wrapper and SDK configuration were retained.

## Build stabilization audit, 12 December 2026

**Both applications compiled and produced debug APKs on the Linux host.** Android Studio submitted the named tasks to Gradle. The host daemon recorded the following results. Times are local to Asia/Dhaka.

| Task | Host result | Evidence |
| --- | --- | --- |
| `:LaurelTrimCustomer:assembleDebug` | `BUILD SUCCESSFUL in 2m 49s`, 64 tasks executed. A second run at 04:58 completed in 7s. | [Customer debug APK](../app/build/outputs/apk/debug/LaurelTrimCustomer-debug.apk) |
| `:LaurelTrimManagement:assembleDebug` | `BUILD SUCCESSFUL in 15s`, 41 tasks executed, 23 up-to-date. | [Management debug APK](../apps/management/build/outputs/apk/debug/LaurelTrimManagement-debug.apk) |
| `:core:testDebugUnitTest` | `BUILD SUCCESSFUL in 44s`. JUnit recorded 4 appointment tests and 9 salon-rule tests, with zero failures, errors or skips. | [Gradle test report](../core/build/reports/tests/testDebugUnitTest/index.html) |
| `:core:assembleDebug` | The host app builds compiled and consumed the library. The separate AAR task has no recorded host completion. The audit shell exited 1 before task execution. | Compiled core classes exist. A stand-alone debug AAR is pending. |

The host task records are in `~/.gradle/daemon/9.6.0/daemon-112314.out.log` (success records at lines 453, 858, 909 and 963). Android Studio's `~/.cache/Google/AndroidStudio2026.2.1/log/idea.log` identifies the submitted tasks and device events. The app sources, module scripts and settings predate both output APKs.

During this audit, SDK Build Tools 36.0.0 `apksigner verify --verbose` verified both APKs with APK Signature Scheme v2. AAPT2 read both packaged manifests and resource tables, including the app labels, launcher activities and `salon_mark`. Both APK archives passed their ZIP integrity check. Each declares minimum API 26 and target API 37.

### Project configuration and issues discovered

| Gradle project | Directory | Packaging |
| --- | --- | --- |
| `:LaurelTrimCustomer` | `app/` | Application ID `studio.laureltrim.customer` |
| `:LaurelTrimManagement` | `apps/management/` | Application ID `studio.laureltrim.management` |
| `:core` | `core/` | Android library shared by both apps |
| `:app` | `app/` | Additional Gradle project pointing to the same customer sources and build directory |

The architecture document describes the first three projects. Studio previously requested `:app:assembleDebug` while Gradle's project list contained only those three, producing `project 'app' not found`. The current settings include the additional name. The host then built `:app:assembleDebug` in 23s. Use `:LaurelTrimCustomer` for the customer app when building both applications. Invoking both customer names would target the same output directory. [Architecture](ARCHITECTURE.md) · [Gradle settings](../settings.gradle.kts)

The executable wrapper pins Gradle 9.6.0 and its distribution SHA-256. AGP 9.4.1 supplies built-in Kotlin compilation. The project uses Kotlin and Compose compiler plugin 2.2.10, Compose BOM 2026.02.01, KSP 2.3.6 and Hilt 2.59.2. Gradle's own `--version` reports embedded Kotlin 2.3.21 for its build logic. Both apps and core compile against SDK 37 with Java 17 source and target compatibility. [Version catalog](../gradle/libs.versions.toml) · [Core build](../core/build.gradle.kts)

Each app applies the Hilt and KSP plugins, has its own Hilt application and activity, and depends on `:core`. The shared Hilt module provides the repository, booking and change-notification interfaces to the ViewModel. A single Navigation Compose 2.9.7 host defines 17 destinations, with distinct customer and staff tabs after authentication. Core also declares Lifecycle, DataStore, WorkManager, Coil, OkHttp, Firebase Messaging, coroutines and ZXing. [Injection](../core/src/main/java/studio/laureltrim/data/BookingModule.kt) · [Navigation and entry screens](../core/src/main/java/studio/laureltrim/presentation/App.kt)

### Linux build diagnosis

This command exited 1 in the audit shell before Gradle configured any project. It produced no new APK or test result.

```sh
JAVA_HOME="$HOME/android-studio/jbr" ./gradlew --offline --no-daemon --console=plain --stacktrace \
  :core:assembleDebug :core:testDebugUnitTest :LaurelTrimCustomer:assembleDebug :LaurelTrimManagement:assembleDebug
```

- **Hostname and interfaces.** `/etc/hostname` and `hostname` give `Xnightmare`. The `127.0.1.1` entry in `/etc/hosts` names an older hostname. Lookup of the current name failed here, while `localhost` resolved to `127.0.0.1`. Sysfs lists `lo` and wireless interface `wlp1s0`. This shell's `/proc/net/dev` lists only `lo`, and `ip -brief address` cannot open a netlink socket. The host Gradle log records both interfaces and a working listener on loopback.
- **Root cause.** The fresh offline build failed in `FileLockContentionHandler → DefaultFileLockCommunicator → InetAddresses.analyzeNetworkInterfaces → NetworkInterface.getAll`. The innermost exception was `java.net.SocketException: Operation not permitted (Socket creation failed)`. Independent IPv4 TCP, IPv4 UDP, IPv6 UDP and netlink probes returned `EPERM` at socket creation, before choosing an address or binding a port. The restricted process reports seccomp filtering. Editing hostname mappings would leave that socket denial in place.
- **Daemon and JDK.** The build failed even with `--offline --no-daemon`. The connected-test invocation with default daemon settings failed at the same service. The shell had no `java` on PATH and no `JAVA_HOME`. Selecting the existing Studio JBR for the command made `./gradlew --version` succeed with Java 25.0.3, matching the project's Java 25 daemon criteria and the successful host daemon. Gradle stopped before dependency resolution or Kotlin compilation.
- **SDK, cache and network.** `local.properties` locates the installed SDK, including platform `android-37.0`, Build Tools 36.0.0 and Platform Tools 37.0.1. The wrapper distribution, AGP, Foojay resolver, Kotlin compiler, Hilt/KSP, Navigation, Compose, WorkManager, Firebase, Coil and other debug artifacts are cached. The host resolved the debug build graph. A cold download and a complete offline resolution remain unverified here. Google Maven, Maven Central and the Plugin Portal failed DNS lookup, and the shell had no HTTP/HTTPS proxy configured.
- **Safe build environment.** Android Studio on this Linux host already demonstrated that the existing build works with ordinary local socket access. Automatic approval review rejected the requested host-context Gradle invocation because sandbox escalation is disabled. The supported next run is from Studio or a normal host terminal using the commands below.

**Files changed and fixes.** This audit updated `docs/PROGRESS.md` only. The earlier task-name failure had already been corrected in the workspace. The audit found no app compiler error requiring a source edit. The JDK selection was scoped to the diagnostic commands.

### Application and backend verification

| Check | Observed result | Still to verify |
| --- | --- | --- |
| Customer launch | On a Samsung SM-A505F at 05:00:35, Studio issued the launcher command and reported a component activation error as the device disconnected. At 05:00:58 it identified the customer process after reconnection. | Successful cold launch through the first rendered screen and startup crash check. |
| Management launch | At 05:02:50 Studio launched the management activity. At 05:02:51 it identified the management process on the same phone. | Rendered Employee ID form and startup crash check. |
| Registration, Employee ID and navigation | The three instrumentation sources compiled directly with Kotlin 2.2.10. Tests cover opening registration and recovery, the employee-only entry form and compact/tablet layouts. | Connected Gradle tasks exited 1 before execution. Form interactions, authenticated navigation, signup and staff sign-in still need device results. |
| Fresh device access | SDK `adb devices -l` exited 1 with `could not install *smartsocket* listener: Operation not permitted`. AVD `Medium_Phone_API_37.0` is installed. The shell has no accessible ADB target or `/dev/kvm`. | Run with an authorized phone or booted emulator on the host. |
| Supabase configuration and Auth | Both packages use the core BuildConfig. For each setting Gradle checks the build-type name first, then the unqualified name, and checks environment before `local.properties` for each name. The current debug URL, client key and Firebase fields were empty. Code handles signup, password login, recovery, OTP, session refresh and Employee ID login through the `staff` function. | Rebuild with the staging HTTPS URL and publishable/anon key. Test registration and an administrator-assigned employee account. |
| PostgreSQL, RPCs and Storage | Eighteen migrations define the schema, RLS, scoped grants, booking functions, payment posting, CRM hardening, Manager salary privacy, schedule guards, `checked_in -> cancelled`, staff `photo_path` identity projection, Realtime and the private `salon-images` bucket. The Android adapter calls Auth, PostgREST RPCs and Storage over HTTPS and requests signed image URLs. Sixteen offline source-contract tests passed. | Run `./supabase/tests/run_pgtap_local.sh` on native PostgreSQL 17 (18 migrations + 102 pgTAP assertions), then push the 6 pending migrations to `otyqjwmeeuhjzowbhnbm` per `docs/LAUNCH_RUNBOOK.md`. |
| Edge Functions and providers | `staff`, `checkout`, `payment-callback` and `dispatch` are present. Gateway JWT checks are disabled in their TOML entries. The handlers use the relevant Auth/permission checks, merchant validation or dispatch secret for each operation. All 26 simulated provider and handler tests passed in this audit. | Verify `staff` Edge Function and disable public signup on `otyqjwmeeuhjzowbhnbm`; SSLCommerz online checkout and FCM `dispatch`/`pg_cron` remain deferred to Post-Launch Phase 3B. Project `otyqjwmeeuhjzowbhnbm` (PostgreSQL `17.12.0.002`) is linked with cached Supabase CLI `3.6.0` and `psql` 18.7 client; no local PostgreSQL server or container runtime is installed. |

The native Node 22.22.1 build in this shell reported `ERR_NO_TYPESCRIPT` on the direct Edge command. Running the same handler and test sources with the installed Babel TypeScript transform gave 26 passes and zero failures. Direct JUnit execution of the host-built test classes with the cached coroutines runtime also returned `OK (13 tests)`.

## Phase record

| Phase | Implementation in the workspace | Verification and remaining work |
| --- | --- | --- |
| 1. Architecture | Separate install targets and application IDs. Shared domain and workspace contracts, data adapters, Hilt injection, Compose presentation, Navigation Compose, WorkManager and encrypted DataStore. | Host Gradle compiled the shared library for both debug applications and assembled both APKs. |
| 2. Brand and UI | Charcoal membership cards, champagne botanical mark, serif headings, warm light and dark palettes, reusable panels, editors, dialogs, navigation, loading and retry states. Reports draw from actual financial events. | Both applications' resources compiled and linked with AAPT2. Compact and tablet Compose layout tests are included. Rendered device review is pending. |
| 3. Customer app | Email/password, verification, recovery, optional phone OTP, profile and photographs, catalog and favorites, live availability, quotes, booking changes, PDF invoices and receipts, membership QR, rewards, gift cards, referrals, reviews, support and inbox. | Booking choices, exact decimal totals, session-expiry boundaries, checkout validation and network-failure behavior passed local tests. Registration, OTP delivery, receipts and image upload await a configured device run. |
| 4. Management app | Employee ID sign-in and authorized onboarding/reset. Role-filtered dashboards, calendar, walk-ins, progress notes, attendance, leave, payroll, commissions, stock movements, CRM, permission editors and financial reports. | Staff sign-in, rate limiting and inactive-account handling passed against simulated Auth responses. The live journey exercises owner, stylist and customer sessions. Execution is pending. |
| 5. Database | Branch-scoped entities, normalized catalog and membership terms, temporal exclusion constraints, protected ledgers, RLS, private Storage policies, explicit function grants, audit triggers and Realtime invalidations. | Sixteen source-contract tests passed. The SQL suite contains 102 assertions runnable via `./supabase/tests/run_pgtap_local.sh` on native PostgreSQL 17. |
| 6. Business workflows | Booking serializes staff allocation and snapshots commercial terms. Membership and gift invoices settle atomically. Service completion creates an invoice. Settlement posts loyalty and commissions. Refunds reverse postings. Inventory records a movement and balance together. | Kotlin and Edge tests passed for the client workflow and gateway boundary. Real database settlement, competing transactions, grants and triggers still need execution. |
| 7. Notifications | Preference-aware inbox and outbox, device registration, FCM HTTP v1 delivery, appointment/shift reminders, leave decisions, rewards, offers, renewal and daily summaries. A scheduler reconciles missed merchant callbacks. | A local test signed the OAuth assertion with an ephemeral key, exercised the FCM request, and checked delivery acknowledgement against a simulated endpoint. Firebase delivery to both installed packages remains pending. |
| 8. Security | Supabase Auth handles passwords. Sessions use Android Keystore. PostgreSQL checks branch, permission and ownership for writes. Financial verification is server-only. Storage uses scoped paths and signed reads. | RPC grant, RLS declaration, manifest and pinned search-path source checks passed. Actual database enforcement and host configuration must be verified in staging. |
| 9. Testing | JVM tests, provider/Edge tests, source-contract checks, transactional SQL tests, two-client booking race and Compose instrumentation for both apps. | JVM, Edge and source-contract results are recorded above. SQL and connected-device suites await execution. |
| 10. Delivery | Android Studio import guide, configuration templates, owner bootstrap, five-minute dispatch schedule and merchant reconciliation instructions. | Both debug APKs passed signature verification. Device acceptance, deployment, merchant sandbox acceptance and release signing remain open. |

## Appointment Availability Bug Resolution, 14 December 2026

- **Root Causes Identified**:
  1. `private.booking_customer(input)` threw Postgres error `P0001: Choose a customer at this branch` when staff (Owner/Manager) queried slot availability without a pre-populated `customer_id` parameter.
  2. `private.slots` required employee schedule entries (`employee_schedules`). Active staff members without configured weekly shifts produced zero generated slots.
  3. `Booking.kt` lacked a customer selector when staff navigated directly from the catalog or home screen.
- **Fixes Applied**:
  - `supabase/migrations/20261213000000_fix_booking_availability.sql`: Updated `private.booking_customer` to allow staff with `schedule.manage` to query general availability with `customer_id = NULL`; updated `private.slots` and `public.available_slots` to compute general availability when `c` is NULL (without seeding default shifts or modifying `staff_finish`).
  - `Booking.kt`: Added Customer Selection dropdown for staff members when `client == null`.
- **Verification Results**:
  - `:core:testDebugUnitTest`: **15 passed, 0 failed**.
  - `:LaurelTrimManagement:assembleDebug`: **BUILD SUCCESSFUL**.

## Customer CRM & Profile Management, 14 December 2026

- **Backend Migration**: `supabase/migrations/20261212001200_crm.sql` adds `phone`, `email`, and `photo_path` to `customers` table, updates `image_access` storage policy for `customer` photos, and adds `customer_create` and `customer_edit` RPC actions to `private.operations` with branch-scoped duplicate phone/email detection.
- **Android Customer Directory & Profile UI**:
  - `People` composable in `Management.kt` featuring customer search by name, phone, email, or customer ID; activity filtering (30, 60, 90, 180 days); and membership tier filters (`REGULAR`, `PREMIUM`, `ELITE`).
  - Full Add Customer form with name, phone, email, birthday, address, city, and internal notes.
  - Detailed Customer Profile cards with profile photo, tier badge, contact details, total spending, visit count, loyalty points, last visit date, edit action, photo upload action, and appointment history navigation.
- **Validation & Domain Rules**: Added `validPhone` and `validEmail` helpers to `SalonRules.kt` and unit tests in `CustomerCrmTest.kt`.
- **Verification Results**:
  - `:core:testDebugUnitTest`: **15 passed, 0 failed**.
  - `:LaurelTrimManagement:assembleDebug`: **BUILD SUCCESSFUL**.

## Official Branding & Logo Integration, 14 December 2026

- **Full Logo Asset Location**: `core/src/main/res/drawable/laurel_trim_logo_full.jpg` (Contains the full gentleman barber portrait, scissors, straight razor, comb, botanical laurel wreath, script typography, and Gents Parlour tagline).
- **Launcher Icon Resources**:
  - `apps/management/src/main/res/drawable/ic_launcher_background.xml` (Deep Charcoal `#0B0B0D` base).
  - `apps/management/src/main/res/drawable/ic_launcher_foreground.xml` (Vector adaptive icon with gold laurel wreath & barber emblem).
  - `apps/management/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`.
- **Login Screen (`AuthScreen`)**:
  - Displays the complete original Laurel & Trim logo artwork prominently at the top.
  - Form layout optimized for mobile viewports with password show/hide toggle and clean spacing.
- **Verification Results**:
  - `:core:testDebugUnitTest`: **13 passed, 0 failed**.
  - `:LaurelTrimManagement:assembleDebug`: **BUILD SUCCESSFUL**.
  - **Device Test**: Deployed and verified on Samsung SM-A505F phone.

## Phase 1 Security Remediation & Pre-Push Hardening, 15 December 2026

- **Pending Local Migrations (17 total; 12 baseline + 5 pending for `otyqjwmeeuhjzowbhnbm` / PostgreSQL `17.12.0.002`)**:
  - `supabase/migrations/20261213000000_fix_booking_availability.sql`: General slot availability browsing for authorized staff when `customer_id` is `NULL`.
  - `supabase/migrations/20261215000000_fix_booking_customer_guards.sql`: Explicit non-`NULL` customer guards on `private.quote`, `public.booking_quote`, `public.available_slots` (with `appointment_id`), and `private.change_booking`.
  - `supabase/migrations/20261215000100_harden_crm_and_security.sql`: Storage `customer/` photo permission tightening, blank-to-`NULL` CRM contact normalization, profile-aware branch contact deduplication (`private.normalize_phone`, `private.customer_contact_exists`), PII gating and `private.revenue_events` net spending in `salon_view('people')`, and `public.customers` audit/Realtime triggers.
  - `supabase/migrations/20261215000200_employee_schedule_clear.sql`: Branch-scoped `schedule_clear` shift removal action with upcoming-appointment protection and `employee_schedules` Realtime invalidations.
  - `supabase/migrations/20261215000300_phase1_security_remediation.sql`: Manager compensation privacy via `private.can_view_compensation` in `staff_payroll` RLS and `salon_view('team')`, finance-only `salon_view('payroll_roster')`, covering index `refunds_payment_id_idx`, active/in-progress/midnight-crossing schedule overlap guards hardened for PG 17 (`::timestamp` `generate_series` bounds + DST-safe `tstzrange`), and branch CRM contact uniqueness across `private.account('profile')` (with sequential `IF` UUID validation), `private.signup()`, and `private.sync_auth_contact()`.
- **Config & Test Suite Sync**:
  - `supabase/config.toml`: Aligned `db.major_version = 17` and set `auth.enable_signup = false` for the management-only single-app workflow.
  - `supabase/tests/salon.test.sql`: Expanded to **94 pgTAP assertions** and anchored `sched_day` to UTC today to eliminate the `00:00–00:15 UTC` midnight boundary window.
  - `supabase/tests/contracts_test.py`: Expanded to **15 offline source-contract checks** covering all Phase 1 security and PG 17 invariants.

## Track A & A2 Launch Readiness (Daily Ops + Release Packaging), 15 December 2026

- **New SQL Migration (18 total; 12 remote baseline + 6 pending for `otyqjwmeeuhjzowbhnbm`)**:
  - `supabase/migrations/20261216000000_track_a_launch_ops.sql`: Allows `checked_in -> cancelled` in `private.change_booking` strictly gated by `private.require('schedule.manage', b.id)` (preserving Phase 0 non-`NULL` customer guards, branch isolation, audit logging, and immediate GiST/schedule slot release) and exposes `employees.photo_path` inside `salon_view('identity')->'staff'` (preserving all Phase 0/1.1 `salon_view` definitions).
- **Daily Shop UX & Reliability (Track A)**:
  - **Silent Stale-While-Revalidate:** Added `RefreshCache` (`core/domain/RefreshCache.kt`), refactored `LiveUpdates.kt`, `SalonViewModel.kt`, `Design.kt` (`Remote`), `Booking.kt`, and `App.kt` to preserve loaded data across 60s ticks, Realtime updates, and transient network drops without cache-wipe flicker.
  - **Client-Side Photo Compression:** Added `PhotoCompressor.kt` (`Dispatchers.IO`, `ImageDecoder` on API 28+ for Samsung HEIC/HEIF & EXIF orientation, `BitmapFactory` + framework `ExifInterface` on API 26–27, `<= 1600px` longest edge, JPEG quality step-down from 82 to guarantee `<= 4.5 MB`, `image/jpeg` upload, live compressing/uploading status).
  - **Check-In Cancel & Customer Flow:** Added `Appointments.canCancel`/`availableTransitions`, `"Cancel checked-in visit"` confirmation in Calendar, and fixed `"Add New Customer"` so `People` refreshes in place while `Booking` supports inline customer creation with immediate auto-selection.
  - **Inbox Badge & Staff Account Polish:** Added top-bar unread count badge (`1`–`99+`), staff photo / Employee ID (`LT-*`) / role / branch display, and self-service Supabase Auth password change (`>= 10` chars + confirmation).
- **Release Packaging, Local PG 17 Runner & Runbook (Track A2)**:
  - `supabase/tests/run_pgtap_local.sh`: Docker-free ephemeral PostgreSQL 17 cluster runner with minimal Supabase compatibility shim (`anon`/`authenticated`/`service_role`, `extensions`/`auth`/`storage`, `btree_gist`, `pgtap`), lexical replay of all 18 migrations, and 102-assertion pgTAP verification.
  - `apps/management/build.gradle.kts` & `apps/management/proguard-rules.pro`: Wired fail-fast `LAUREL_RELEASE_*` signing config (zero impact on debug builds), enabled R8 minification (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`), and added minimal ProGuard keep rules. Verified end-to-end with a throwaway `/tmp` keystore (deleted immediately afterward): `:LaurelTrimManagement:assembleRelease` succeeded producing a **3.1 MB (`3,213,111` bytes)** signed release APK.
  - **Legacy `:app` / Customer-Route Audit:** `:LaurelTrimManagement` depends only on `:core` (never `:app`/`:LaurelTrimCustomer`). `MainActivity` hardcodes `management = true`, `SalonViewModel.enter()` rejects non-staff sessions, hosted Auth disables public signup (`enable_signup = false`), and R8 prunes unreachable branches; full removal of legacy `:app` and unused `:core` customer routes/`zxing` is safely deferred to Post-Launch Phase 3B.
  - `docs/LAUNCH_RUNBOOK.md`: Complete 8-step flagship rollout runbook (Git backup, local PG 17 pgTAP gate, remote backup, `db push --dry-run`/push, Auth hardening, production keystore & release APK, SM-A505F acceptance checklist, Phase 3B deferrals).
- **Verification Results**:
  - `:core:testDebugUnitTest`: **38 passed, 0 failed, 0 skipped** (`AppointmentsTest` 16, `SalonRulesTest` 16, `CustomerCrmTest` 3, `RefreshCacheTest` 3).
  - `:LaurelTrimManagement:assembleDebug`: **BUILD SUCCESSFUL**.
  - `:LaurelTrimManagement:assembleRelease` (throwaway `/tmp` key, cleaned up): **BUILD SUCCESSFUL** (**3.1 MB / 3,213,111 bytes**).
  - `supabase/tests/contracts_test.py`: **16 passed, 0 failed**.
  - `supabase/tests/provider.test.mjs`: **11 passed, 0 failed**.
  - `supabase/tests/salon.test.sql`: **102 pgTAP assertions** (ready to run via `./supabase/tests/run_pgtap_local.sh`).

## Earlier implementation checks

| Check | Result |
| --- | --- |
| Kotlin/JUnit domain tests | **38 passed** via `:core:testDebugUnitTest`. |
| Staff, payment, refund, reconciliation and notification cases | **26 passed** under Node using the actual handler sources transpiled by TypeScript, with simulated Supabase, merchant, OAuth and FCM responses (**11 passed** via direct `provider.test.mjs`). |
| Offline source contracts | **16 passed**. Checks cover RPC existence and grants, definer search paths, RLS declarations, CRM/salary/schedule/`checked_in -> cancelled` security invariants and app packaging. |
| TypeScript | Strict checking of the eight Edge source files reported zero diagnostics using the standard web libraries and the two Deno host API declarations used by the functions. |
| Android resources | AAPT2 compiled and linked the resources for both packages against API 37. |
| Kotlin syntax | Android Studio's Kotlin parser read 27 source files and build scripts with zero syntax errors. |
| Configuration | Both TOML files and both Python test sources parsed. |

## Run the remaining checks

### Android host build and device

Run from a normal Linux host terminal. For live sign-in, first set `LAUREL_DEBUG_SUPABASE_URL` and `LAUREL_DEBUG_SUPABASE_KEY` in the existing ignored `local.properties` or the build environment. Use the same HTTPS staging project for both apps. The entry-form instrumentation can run with empty backend settings on a signed-out test device.

```sh
cd "$HOME/AndroidStudioProjects/LaurelTrim"
export JAVA_HOME="$HOME/android-studio/jbr"
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
./gradlew --version
./gradlew --offline --rerun-tasks --console=plain :core:assembleDebug :core:testDebugUnitTest :LaurelTrimCustomer:assembleDebug :LaurelTrimManagement:assembleDebug
```

If Gradle identifies a missing cached dependency, run the same build with repository access.

```sh
./gradlew --rerun-tasks --console=plain :core:assembleDebug :core:testDebugUnitTest :LaurelTrimCustomer:assembleDebug :LaurelTrimManagement:assembleDebug
```

Use one authorized device or emulator. Check each screen while its app is in the foreground and inspect the package's Logcat for startup exceptions.

```sh
adb devices -l
adb install -r app/build/outputs/apk/debug/LaurelTrimCustomer-debug.apk
adb install -r apps/management/build/outputs/apk/debug/LaurelTrimManagement-debug.apk
adb shell am start -W -S -n studio.laureltrim.customer/.MainActivity
adb shell pidof studio.laureltrim.customer
adb shell am start -W -S -n studio.laureltrim.management/.MainActivity
adb shell pidof studio.laureltrim.management
./gradlew --console=plain :LaurelTrimCustomer:connectedDebugAndroidTest :LaurelTrimManagement:connectedDebugAndroidTest :core:connectedDebugAndroidTest
```

On the configured staging build, register a test customer and open Services, Visits and Account. Use a provisioned Employee ID to sign in to Management and open Calendar and My shift. Check Back navigation in both apps. Record the device/API, cold-start result and connected-test results.

### Backend

On a development machine with the Supabase CLI and Docker, start a disposable local stack from the project root. The reset replaces the local test database.

```sh
supabase start >/dev/null
supabase db reset --local
supabase test db supabase/tests/salon.test.sql
```

Serve the Edge Functions locally in a second terminal with `supabase functions serve`. For the local journey, use local Auth email/password with email confirmations disabled. Export `TEST_ANON_KEY` and `TEST_SERVICE_ROLE_KEY` from this disposable stack and run the journey.

```sh
python3 supabase/tests/local_journey.py
```

The journey provisions an isolated branch and test identities, registers two customers, signs in the owner and stylist, submits two simultaneous requests for one interval, checks scoped visibility, retries the successful command and verifies cancellation releases the slot. The fixture and audit records stay in that local stack until its next reset.

The following checks also run independently. The Edge command uses an official Node 22+ build with TypeScript transformation support.

```sh
python3 supabase/tests/contracts_test.py
node --experimental-transform-types --test --experimental-test-isolation=none supabase/tests/*.test.mjs
```

Use a fresh app installation for the sign-in instrumentation tests. Complete one staging acceptance journey on a compact phone and a tablet. Verify signup and recovery email, phone OTP, process restart, offline retry, QR, image upload, PDF export, and cross-device calendar updates. Use an enabled SSLCommerz sandbox merchant to test successful, cancelled, delayed and refunded checkouts, including an interrupted redirect. Verify Firebase delivery and notification opt-outs with both packages installed. These checks establish release readiness against the salon's actual configuration.
