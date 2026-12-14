# LAUREL & TRIM

This Android Studio workspace contains two Kotlin applications and one Supabase backend.

| Run target | Android package | Entry point |
| --- | --- | --- |
| LaurelTrimCustomer | `studio.laureltrim.customer` | Customer registration, booking, membership and wallet |
| LaurelTrimManagement | `studio.laureltrim.management` | Employee ID login, salon calendar, team and operations |

Open the directory containing this README and `settings.gradle.kts`. The existing `app` directory holds the customer app. Both APKs can be installed on the same device. The minimum device version is Android 8.0 (API 26). The project retains the original API 37 SDK and Gradle 9.6 wrapper.

## Connect a salon environment

1. Create a Supabase project for the salon. Install the Supabase CLI, sign in, and run the following commands from this directory.

   ```sh
   supabase link --project-ref YOUR_PROJECT_REF
   supabase db push
   supabase functions deploy staff
   supabase functions deploy checkout
   supabase functions deploy payment-callback
   supabase functions deploy dispatch
   ```

2. In Supabase Authentication, enable email/password and email confirmation. Set the **Confirm signup** and **Reset password** email templates to include the verification code `{{ .Token }}`. The app submits that code to Supabase Auth. Configure the public site URL and email change template for email address changes. To enable phone sign-in, configure the SMS provider and OTP limits. Add production SMTP before sending customer email.

3. For the first owner, use Supabase Authentication → Users → Add user to create a confirmed account with a secure password after the migrations are installed. Copy its Auth user UUID. With a PostgreSQL connection configured through standard `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER` and your credential store, run the bootstrap script. It prints the generated Employee ID. The management app accepts that ID and the Auth password.

   ```sh
   psql -v owner_id='YOUR_AUTH_USER_UUID' -v owner_name='Owner name' -f supabase/admin/bootstrap-owner.sql
   ```

4. In Android Studio, append the public configuration from `local.properties.example` to the existing `local.properties`. Set `LAUREL_DEBUG_SUPABASE_URL` to the project's HTTPS URL and `LAUREL_DEBUG_SUPABASE_KEY` to its publishable or legacy anon key. Environment variables with the same names also work. Each key supports a `LAUREL_RELEASE_` prefix and an unqualified `LAUREL_` fallback. Use the same Supabase environment for the two apps.

5. For push delivery, add both Android packages to one Firebase project. Set the public Firebase API key, project ID, sender ID, and the **separate Firebase app ID for each package** in the Android configuration. Enable the FCM HTTP v1 API. Configure `FIREBASE_SERVICE_ACCOUNT_JSON` on the server using a service identity authorized to send FCM messages. The apps initialize Firebase from the build settings. Android 13+ users can grant notification permission in Account.

6. Copy `supabase/functions/.env.example` into an ignored local `.env` file. Populate the merchant credentials, Firebase service account JSON on one line, and a randomly generated `DISPATCH_SECRET`. Set the Edge environment using `supabase secrets set --env-file PATH_TO_ENV_FILE`. Hosted Edge Functions receive the Supabase service-role key from Supabase. Android receives only public client configuration.

7. In Supabase Vault, store `salon_project_url` and `salon_dispatch_secret`. Use the same secret configured for `DISPATCH_SECRET`. Run `supabase/admin/schedule.sql` in the SQL editor to schedule dispatch every five minutes. It generates reminders, renewals, shift notices, birthday awards and summaries, reconciles gateway results, and drains the push outbox. Realtime uses the `public.salon_changes` publication entry installed by the migrations. Each client reloads data through its authorized projection after a change or reconnect.

## Build and run

Use the Android Studio bundled JDK 25 and install Android SDK platform 37 and build tools 36.0.0. Allow Gradle to resolve the declared dependencies from Google Maven, Maven Central and the Gradle Plugin Portal. Sync the project and run either target on an emulator or device. The following commands build both debug APKs and run the Android tests.

```sh
./gradlew :LaurelTrimCustomer:assembleDebug :LaurelTrimManagement:assembleDebug :core:testDebugUnitTest
./gradlew :LaurelTrimCustomer:connectedDebugAndroidTest :LaurelTrimManagement:connectedDebugAndroidTest :core:connectedDebugAndroidTest
```

For distribution, configure the production public settings with the release prefix, then use Android Studio’s **Generate Signed Bundle / APK** for each application with the organization's signing identity.

## Put the first service on the calendar

1. Sign into Management with the owner Employee ID. Open **Tools → Team directory**, add a stylist, assign a skill, and set a weekly shift. Give the employee their generated ID and initial password through your normal onboarding process.
2. Open **Tools → Services** and create an available service with its category, duration, price and required skills. Featured services appear on the customer home. A stylist must have the service permission, every required skill, an open shift and a free interval to appear in booking availability.
3. Configure membership terms, rates, booking priority, rewards and offers under **Memberships, offers & rewards**. Regular access is available at registration. Paid plan prices and discount rates come from the database. The initial catalog contains category and role definitions. Services, staff, prices, promotions and sales figures come from the salon.
4. Register in the customer app, book the service, then open the management calendar. A receptionist or manager checks the customer in. The assigned stylist starts and completes service. Completion creates the invoice. A cashier can collect cash, or the customer can open Wallet and pay through hosted checkout. The wallet includes a PDF invoice or receipt.

## Payment and membership behavior

- The initial branch uses Asia/Dhaka time and BDT. Booking ranges use timezone-aware timestamps. Currency amounts use PostgreSQL decimals. The SSLCommerz implementation supports BDT.
- Card, bKash, Nagad and general online payments use the salon's enabled SSLCommerz hosted channels. Configure merchant sandbox credentials first. A customer supplies verified email, contact phone and billing details in Account. Card entry takes place at the provider.
- The Edge callback queries the merchant validation API. PostgreSQL checks the transaction ID, amount, currency and unique provider reference before posting. Dispatch checks pending transactions if a callback is missed. Cash collection requires a cashier permission. Opening a checkout reserves that invoice's tender until the provider settles or confirms failure.
- Each purchased membership stores its benefits. A new paid term activates on collection. Changing plans replaces the active term immediately. Cancelling a membership ends paid benefits and restores Regular access. Enabling automatic renewal authorizes payment from a sufficient customer-owned gift balance when the term expires. An uncovered renewal creates a payable invoice. Direct recurring card and mobile-wallet debits require a separate merchant mandate integration.
- Gift card proceeds enter cash receipts at purchase. Revenue recognizes the service or subscription on settlement, including redemption of a gift balance. Profit deducts refunds, commissions, salaries, operating expenses and consumed inventory. Loyalty and commission reversals use cumulative refunded amounts.
- Hosted refunds reserve the amount, submit a merchant refund and post the ledger reversal after verification. If the merchant accepts a refund and the network fails before returning its reference, the reservation stays in `private.gateway_refund_requests`. Reconcile the merchant record and attach the provider refund reference through the service operator before issuing another refund.

## Verification and project map

The phase report records the executed checks, external dependencies and outstanding verification. The architecture document maps the modules, schema and screens.

- [Development and verification report](docs/PROGRESS.md)
- [Architecture, folder structure and design](docs/ARCHITECTURE.md)
- [Database migrations](supabase/migrations)
- [Integration tests](supabase/tests)
# LaurelTrim
# LaurelTrim
# LaurelTrim
# LaurelTrim
# LaurelTrim
# LaurelTrim
