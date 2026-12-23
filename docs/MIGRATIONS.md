# LAC - Labourers-Attendance and Calculator — Backend Migrations, Secrets & Setup Guide

## 1. Free & Unlocked Contractor and Labour Roles Migration (Existing Users)
Both the **Contractor** and **Labour** roles (as well as **Guest**) in **LAC - Labourers-Attendance and Calculator** are completely free and fully unlocked for all new and existing users.
There are no Contractor or Labour subscriptions, plans, paywalls, 3-day trials, manual UTR approvals, or subscription redeem codes.
Direct Contractor-to-Labourer wage payments (`UpiPaymentHelper`, `WagePaymentRepository`, `wagePaymentService.ts`, `salary_records`, `payment_details`, `payments`) remain 100% active and unaffected.

Run the safe, idempotent migration script against the project Firestore database (`ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722`) to ensure all existing Contractor and Labour accounts have `roleLocked: false`, `contractorUnlocked: true`, `labourUnlocked: true`, `contractorState: "FREE_UNLOCKED"`, `labourState: "FREE_UNLOCKED"`, and `plan_source: "FREE"`, and to resolve any legacy lock, trial, or expiry reminder cards in `users/{uid}/notifications`. Existing profile, worker, attendance, offer, rating, and salary data is preserved untouched.

```bash
# 1. Dry run (no writes — prints summary of affected accounts and notifications)
npm --prefix functions run migrate:unlock-contractors -- --dry-run

# 2. Live migration (paginated, 400 writes/batch, safe to re-run)
npm --prefix functions run migrate:unlock-contractors
```

## 2. Active Backend Collections & Server-Only Collections
- `users/{uid}` — user profile, role (`LABOUR`, `CONTRACTOR`, `GUEST`), notification settings, theme & language preferences
- `payment_details/{labourId}` — labourer UPI/contact details (owner-writable; single-doc read by Contractors when `consentSubscribedContact == true`; bulk `list` denied for anti-scraping)
- `salary_records/{recordId}` & `payments/{paymentId}` — Labourer wage records and direct wage payments (unaffected)
- `contact_reveal_logs/{logId}` (server-only) — immutable audit log of every worker phone reveal
- `contact_reveal_rate_limits/{uid}` (server-only) — hourly (`20/hr`) and daily (`60/day`) anti-scraping rate limits for `revealWorkerPhone`
- `lucky_usage/{uid}` (server-only) — per-user Lucky AI hourly (`30/hr`), daily (`100/day`), and daily token cap (`60,000 tokens/day`)

Retired subscription/trial/redeem/UTR collections (`subscriptions`, `redemptions`, `subscription_orders`, `subscription_invoices`, `manual_utr_submissions`, `orders`, `contractor_orders`, `subscription_plans`, `redeemCodes`, `redeem_codes`, `redeem_code_logs`, `redeem_attempts`, `redeem_rate_limits`, `trial_claims`, `trials`, `play_purchases`, `processedEvents`, `app_config`) are no longer used and are explicitly denied to all clients in `firestore.rules`.

## 3. Configure Backend Secrets (GCP Secret Manager)
- **Worker Wage Payments (`wagePaymentService.ts`)** — Razorpay secrets (used strictly for worker wages, never for subscriptions):
  ```bash
  firebase functions:secrets:set RAZORPAY_KEY_ID --project tavorya
  firebase functions:secrets:set RAZORPAY_KEY_SECRET --project tavorya
  firebase functions:secrets:set RAZORPAY_WEBHOOK_SECRET --project tavorya
  ```
- **Lucky AI Assistant**:
  ```bash
  firebase functions:secrets:set GEMINI_API_KEY --project tavorya
  ```
*(Retired subscription billing secrets `REVENUECAT_SECRET_API_KEY`, `REVENUECAT_WEBHOOK_AUTH_TOKEN`, `PHONEPE_*`, and `CASHFREE_*` are no longer referenced and can be removed from Secret Manager.)*

## 4. Deploy Firestore Rules & Cloud Functions
```bash
firebase deploy --only firestore:rules --project tavorya
npm --prefix functions run build
npm --prefix functions test
firebase deploy --only functions --project tavorya
```
*(When deploying Cloud Functions after removing the deleted subscription/Play/RevenueCat/redeem/UTR/cron functions, confirm deletion of the obsolete endpoints when prompted by the Firebase CLI.)*
