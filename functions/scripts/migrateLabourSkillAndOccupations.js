#!/usr/bin/env node
/**
 * Safe, idempotent Firestore migration for Labourer & Contractor-Added Labourer profiles:
 *
 * 1. `labour_profiles`:
 *    - Backfills `occupations: [occupation]` when `occupations` is missing/empty.
 *    - Initializes `skillLevel: ""` when missing (so the app shows the one-tap "Choose Skilled / Unskilled" prompt card
 *      on the Labourer dashboard without assuming a skill level).
 *    - Initializes `isBusy: false`, `hiredByContractorId: ""`, `currentHireRequestId: ""` only if missing.
 *
 * 2. `laborProfiles` (contractor-added labourers):
 *    - Backfills `occupations: [occupation]` when missing/empty.
 *    - Initializes `skillLevel: ""` when missing.
 *    - Initializes `availableForOtherContractors: true`, `contactPublicConsent: false`, `isBusy: false`,
 *      `hiredByContractorId: ""`, `hiredByContractorName: ""`, `currentHireRequestId: ""` only if missing.
 *
 * ZERO data loss: never overwrites existing values.
 *
 * Usage:
 *   npm --prefix functions run migrate:labour-skills -- --dry-run
 *   npm --prefix functions run migrate:labour-skills
 */

const { initializeApp, getApps } = require("firebase-admin/app");
const { FieldValue, getFirestore } = require("firebase-admin/firestore");

const DRY_RUN = process.argv.includes("--dry-run");
const DATABASE_ID = (
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722"
).trim();
const PAGE_SIZE = 400;

function buildLabourProfilePatch(data) {
  const patch = {};
  const primaryOcc = typeof data.occupation === "string" ? data.occupation.trim() : "";
  if (!Array.isArray(data.occupations) || data.occupations.length === 0) {
    if (primaryOcc) {
      patch.occupations = [primaryOcc];
    }
  }
  if (typeof data.skillLevel !== "string") {
    patch.skillLevel = "";
  }
  if (typeof data.isBusy !== "boolean") {
    patch.isBusy = false;
  }
  if (typeof data.hiredByContractorId !== "string") {
    patch.hiredByContractorId = "";
  }
  if (typeof data.currentHireRequestId !== "string") {
    patch.currentHireRequestId = "";
  }
  if (Object.keys(patch).length === 0) return null;
  patch.updatedAt = FieldValue.serverTimestamp();
  return patch;
}

function buildManagedProfilePatch(data) {
  const patch = {};
  const primaryOcc = typeof data.occupation === "string" ? data.occupation.trim() : "";
  if (!Array.isArray(data.occupations) || data.occupations.length === 0) {
    if (primaryOcc) {
      patch.occupations = [primaryOcc];
    }
  }
  if (typeof data.skillLevel !== "string") {
    patch.skillLevel = "";
  }
  if (typeof data.availableForOtherContractors !== "boolean") {
    patch.availableForOtherContractors = true;
  }
  if (typeof data.contactPublicConsent !== "boolean") {
    patch.contactPublicConsent = false;
  }
  if (typeof data.isBusy !== "boolean") {
    patch.isBusy = false;
  }
  if (typeof data.hiredByContractorId !== "string") {
    patch.hiredByContractorId = "";
  }
  if (typeof data.hiredByContractorName !== "string") {
    patch.hiredByContractorName = "";
  }
  if (typeof data.currentHireRequestId !== "string") {
    patch.currentHireRequestId = "";
  }
  if (Object.keys(patch).length === 0) return null;
  patch.updatedAt = FieldValue.serverTimestamp();
  return patch;
}

async function migrateCollection(db, collectionName, buildPatchFn) {
  let lastDoc = null;
  let scanned = 0;
  let updated = 0;

  while (true) {
    let query = db.collection(collectionName).orderBy("__name__").limit(PAGE_SIZE);
    if (lastDoc) query = query.startAfter(lastDoc);
    const snap = await query.get();
    if (snap.empty) break;

    let batch = db.batch();
    let batchOps = 0;

    for (const doc of snap.docs) {
      scanned++;
      const patch = buildPatchFn(doc.data() || {});
      if (patch) {
        updated++;
        if (!DRY_RUN) {
          batch.set(doc.ref, patch, { merge: true });
          batchOps++;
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

  return { scanned, updated };
}

async function runMigration() {
  if (getApps().length === 0) {
    initializeApp();
  }
  const db = getFirestore(DATABASE_ID);
  console.log(
    `[migrateLabourSkillAndOccupations] Starting (${DRY_RUN ? "DRY-RUN" : "LIVE"}) on database="${DATABASE_ID}"...`
  );

  const labourStats = await migrateCollection(db, "labour_profiles", buildLabourProfilePatch);
  const managedStats = await migrateCollection(db, "laborProfiles", buildManagedProfilePatch);

  console.log(
    JSON.stringify(
      {
        dryRun: DRY_RUN,
        databaseId: DATABASE_ID,
        labour_profiles: labourStats,
        laborProfiles: managedStats,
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
      console.error("[migrateLabourSkillAndOccupations] Failed:", err);
      process.exit(1);
    });
}

module.exports = { buildLabourProfilePatch, buildManagedProfilePatch };
