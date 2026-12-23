#!/usr/bin/env bash
set -euo pipefail

PROJECT_ID="tavorya"

echo "==> Installing & building Cloud Functions (asia-south1)..."
npm --prefix functions ci --no-audit --no-fund
npm --prefix functions run build
npm --prefix functions test

echo "==> Selecting Firebase project: ${PROJECT_ID}"
firebase use "${PROJECT_ID}"

echo "==> Deploying Cloud Functions, Firestore rules, and Firestore composite indexes..."
firebase deploy --only functions,firestore:rules,firestore:indexes --project "${PROJECT_ID}"

echo "==> Done! Remember to configure required secrets in Firebase Secret Manager (worker wage payments) if not already set:"
echo "    firebase functions:secrets:set RAZORPAY_KEY_ID --project ${PROJECT_ID}"
echo "    firebase functions:secrets:set RAZORPAY_KEY_SECRET --project ${PROJECT_ID}"
echo "    firebase functions:secrets:set RAZORPAY_WEBHOOK_SECRET --project ${PROJECT_ID}"
