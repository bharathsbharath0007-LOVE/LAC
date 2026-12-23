#!/usr/bin/env node
/**
 * Safe, idempotent Firestore migration: Unlock Contractor role for all existing users.
 *
 * What it does (with ZERO data loss):
 * 1. Scans all documents in `users` in pages of 400 on LAC - Labourers-Attendance and Calculator's Firestore database.
 * 2. Sets legacy lock/subscription flags to unlocked defaults:
 *      - roleLocked: false
 *      - contractorUnlocked: true
 *      - contractorState: "FREE_UNLOCKED"
 *      - plan_source: "FREE"
 *      - contractorUnlockMethod: "FREE"
 *    while preserving EVERY existing profile, phone, KYC, offer, attendance, salary, and rating field.
 * 3. Resolves any stale unresolved Contractor lock / trial / expiry / renewal reminder
 *    notifications in `users/{uid}/notifications` so existing Contractors immediately
 *    stop seeing outdated subscription alerts.
 *
 * Usage:
 *   # Dry run first (recommended — prints counts, writes nothing):
 *   npm --prefix functions run migrate:unlock-contractors -- --dry-run
 *
 *   # Apply migration live:
 *   npm --prefix functions run migrate:unlock-contractors
 */

const { initializeApp, getApps } = require("firebase-admin/app");
const { FieldValue, getFirestore } = require("firebase-admin/firestore");

const DRY_RUN = process.argv.includes("--dry-run");
const DATABASE_ID = (
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722"
).trim();
const PAGE_SIZE = 400;
const STALE_LOCK_ROUTES = new Set(["open_subscription", "subscription"]);
const STALE_LOCK_TITLES = [
  "contractor role locked",
  "labour role locked",
  "trial ended",
  "subscription expired",
  "subscription expires",
  "renew before your plan expires",
  "unlock contractor",
  "unlock problem",
  "free trial",
];

function isStaleLockNotification(data) {
  if (!data || data.resolved === true) return false;
  const route = String(data.actionRoute || "").trim().toLowerCase();
  if (STALE_LOCK_ROUTES.has(route)) return true;
  const title = String(data.title || "").trim().toLowerCase();
  if (STALE_LOCK_TITLES.some((needle) => title.includes(needle))) return true;
  const related = String(data.relatedEntityId || "").trim().toLowerCase();
  return related === "contractor_lock" || related === "subscription_expiry_reminder";
}

function buildUnlockPatch(userData) {
  const role = String(userData.role || "").trim().toUpperCase();
  const hasLegacyLock =
    userData.roleLocked === true ||
    userData.contractorState === "LOCKED" ||
    userData.contractorUnlocked === false ||
    userData.labourState === "LOCKED" ||
    userData.labourUnlocked === false ||
    Boolean(userData.subscriptions) ||
    Boolean(userData.contractorAccessUntil) ||
    Boolean(userData.labourAccessUntil);

  if (role !== "CONTRACTOR" && role !== "LABOUR" && !hasLegacyLock) {
    return null;
  }

  const alreadyMigrated =
    userData.roleLocked === false &&
    userData.contractorUnlocked === true &&
    userData.labourUnlocked === true &&
    userData.contractorState === "FREE_UNLOCKED" &&
    userData.labourState === "FREE_UNLOCKED" &&
    userData.plan_source === "FREE";

  if (alreadyMigrated) return null;

  return {
    roleLocked: false,
    contractorUnlocked: true,
    labourUnlocked: true,
    contractorState: "FREE_UNLOCKED",
    labourState: "FREE_UNLOCKED",
    plan_source: "FREE",
    contractorUnlockMethod: "FREE",
    serverUpdatedAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  };
}

async function runMigration() {
  if (getApps().length === 0) {
    initializeApp();
  }
  const db = getFirestore(DATABASE_ID);

  console.log(
    `[migrateUnlockAllContractors] Starting (${DRY_RUN ? "DRY-RUN" : "LIVE"}) on database="${DATABASE_ID}"...`
  );

  let lastDoc = null;
  let totalUsersScanned = 0;
  let totalUsersUpdated = 0;
  let totalNotificationsResolved = 0;

  while (true) {
    let query = db.collection("users").orderBy("__name__").limit(PAGE_SIZE);
    if (lastDoc) {
      query = query.startAfter(lastDoc);
    }
    const snap = await query.get();
    if (snap.empty) break;

    let batch = db.batch();
    let batchOps = 0;

    for (const userDoc of snap.docs) {
      totalUsersScanned++;
      const data = userDoc.data() || {};
      const patch = buildUnlockPatch(data);
      if (patch) {
        totalUsersUpdated++;
        if (!DRY_RUN) {
          batch.set(userDoc.ref, patch, { merge: true });
          batchOps++;
        }
      }

      // Resolve any stale unresolved lock or expiry reminder notifications
      const notifSnap = await userDoc.ref
        .collection("notifications")
        .where("resolved", "==", false)
        .get();

      for (const notifDoc of notifSnap.docs) {
        if (isStaleLockNotification(notifDoc.data())) {
          totalNotificationsResolved++;
          if (!DRY_RUN) {
            batch.update(notifDoc.ref, {
              resolved: true,
              showOnHome: false,
              updatedAt: FieldValue.serverTimestamp(),
            });
            batchOps++;
          }
        }
      }

      if (!DRY_RUN && batchOps >= 400) {
        await batch.commit();
        batch = db.batch();
        batchOps = 0;
      }
    }

    if (!DRY_RUN && batchOps > 0) {
      await batch.commit();
    }

    lastDoc = snap.docs[snap.docs.length - 1];
    if (snap.size < PAGE_SIZE) break;
  }

  console.log(
    JSON.stringify(
      {
        dryRun: DRY_RUN,
        databaseId: DATABASE_ID,
        totalUsersScanned,
        totalUsersUpdated,
        totalNotificationsResolved,
      },
      null,
      2
    )
  );
}

if (require.main === module) {
  runMigration()
    .then(() => process.exit(0))
    .catch((err) => {
      console.error("[migrateUnlockAllContractors] Failed:", err);
      process.exit(1);
    });
}

module.exports = { buildUnlockPatch, isStaleLockNotification };
