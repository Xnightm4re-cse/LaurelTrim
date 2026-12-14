# LAUREL & TRIM
## Architecture and implementation plan

Open this directory as one Android Studio project. The existing `app` directory is the customer application. The management APK has a separate application ID, Android sandbox, sign-in flow and launcher.

```
app/                          LaurelTrimCustomer
apps/management/              LaurelTrimManagement
core/src/main/java/studio/laureltrim/
  domain/                     session, booking and money contracts
  contract/                   workspace read/write port and shared projections
  data/                       Auth, PostgREST, Storage, encrypted persistence, FCM
  presentation/               shared ViewModel, navigation, forms and design system
supabase/migrations/          ordered PostgreSQL schema, authorization and workflows
supabase/functions/           staff identity, hosted checkout, callbacks and push delivery
supabase/tests/               transactional integration and authorization checks
docs/                         installation, architecture and verification record
```

The apps use Kotlin, Compose, Navigation Compose, Hilt, coroutines and observable ViewModel state. Both use the same Supabase Auth tenant and PostgREST RPCs. PostgreSQL owns permission checks, appointment range exclusion, price snapshots, ledger posting and idempotency. Supabase Storage holds photographs. Firebase sends push messages from a transactional notification outbox. Android WorkManager retries device registration. The apps store refresh credentials encrypted with a key held in Android Keystore.

## Data model

| Area | Relationships |
| --- | --- |
| Identity | An auth user owns a profile and a customer or employee record. Employees belong to a branch and receive permissions through assigned roles. Public stylist information is projected independently of payroll. |
| Availability | Services belong to categories and require skills. Employee skills, weekday shifts, approved leave and occupied time ranges constrain availability. An appointment owns service snapshots and reserves a half-open time interval. |
| Membership | A tier has configurable plans and benefits. Each subscription captures purchased terms. Booking snapshots the applicable price, discounts, commission and points rate. Regular can be free. |
| Money | Each charge targets an appointment, subscription or gift card. Successful settlement records actual receipts. Refunds reverse earnings and points proportionally. Salaries and expenses enter profit reports separately. |
| Operations | Attendance and leave track employees. Products have stock movement ledgers and suppliers. Reviews, preferences, favorites, referrals, messages and notifications belong to the relevant account. |
| Audit | Permission-checked commands, provider settlement, and administrative record changes produce persistent audit records. |

## Interface

The studio opens with a serif welcome, next appointment, charcoal digital membership card and gold booking action. Booking proceeds through service, stylist, local date, available time and a server quote. Employees open on their shift and assigned schedule. Owners and managers have branch-level calendar, people and operations tools. Wide screens center the content and group related cards. Empty states use real query results.

## Roadmap

1. Preserve the existing Android toolchain, add the second application and shared library, then verify the baseline.
2. Install schema, authorization, booking transactions and payment ledgers. Verify time boundaries and access rules.
3. Integrate customer and staff authentication, session restoration and role-aware navigation.
4. Implement the full booking, membership, salon operations and payment journeys against shared RPCs.
5. Connect messaging, photography, hosted checkout and settlement. Configure providers per environment.
6. Run unit, integration and device checks. Track external prerequisites and verification outcomes in PROGRESS.md.
