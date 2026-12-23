const { test } = require("node:test");
const assert = require("node:assert/strict");

const {
  LUCKY_SYSTEM_PROMPT,
  maskPhoneNumber,
  normalizePhone,
  shouldShowOnHome,
} = require("../lib/config");
const {
  buildPaymentAlertCopy,
  classifyPaymentStatus,
} = require("../lib/notifications/paymentTrigger");
const {
  assertContractorRole,
  evaluateContactRevealRateLimit,
} = require("../lib/workers/revealWorkerPhone");
const {
  buildLuckySystemPrompt,
  evaluateLuckyRateLimitAndBudget,
  trimLuckyHistory,
} = require("../lib/lucky/luckyProxy");
const {
  buildUnlockPatch,
  isStaleLockNotification,
} = require("../scripts/migrateUnlockAllContractors");

test("1. Notification routing rule: ONLY critical role and critical payment appear on Home", () => {
  assert.equal(shouldShowOnHome("role", "critical"), true);
  assert.equal(shouldShowOnHome("payment", "critical"), true);

  assert.equal(shouldShowOnHome("role", "normal"), false);
  assert.equal(shouldShowOnHome("payment", "normal"), false);
  assert.equal(shouldShowOnHome("offer", "critical"), false);
  assert.equal(shouldShowOnHome("offer", "normal"), false);
  assert.equal(shouldShowOnHome("system", "critical"), false);
  assert.equal(shouldShowOnHome("system", "normal"), false);
});

test("2. Labour payment status classification triggers critical alerts on issue statuses and resolves on settlement", () => {
  assert.equal(classifyPaymentStatus("pending"), "issue");
  assert.equal(classifyPaymentStatus("DELAYED"), "issue");
  assert.equal(classifyPaymentStatus("failed"), "issue");
  assert.equal(classifyPaymentStatus("disputed"), "issue");
  assert.equal(classifyPaymentStatus("settled"), "settled");
  assert.equal(classifyPaymentStatus("PAID"), "settled");

  const copy = buildPaymentAlertCopy({
    status: "delayed",
    amount: 4500,
    counterpartyName: "Ramesh",
  });
  assert.match(copy.title, /delayed/i);
  assert.match(copy.body, /4500/);
});

test("3. Contractor contact reveal allows any Contractor immediately (free & unlocked) and blocks non-Contractor roles", () => {
  const pastMs = Date.parse("2025-01-01T00:00:00.000Z");

  // Brand-new Contractor with zero subscription fields -> ALLOWED immediately
  const newContractor = assertContractorRole({ role: "CONTRACTOR" });
  assert.equal(newContractor.role, "CONTRACTOR");
  assert.equal(newContractor.planSource, "FREE");

  // Existing Contractor with expired legacy timestamp -> STILL ALLOWED immediately
  const legacyContractor = assertContractorRole({
    role: "CONTRACTOR",
    contractorAccessUntil: { toMillis: () => pastMs },
    subscriptions: {
      CONTRACTOR: { status: "EXPIRED", endAt: { toMillis: () => pastMs } },
    },
  });
  assert.equal(legacyContractor.role, "CONTRACTOR");
  assert.equal(legacyContractor.planSource, "FREE");

  // Non-contractor roles (Labourer & Guest) -> DENIED on Contractor-only revealWorkerPhone
  assert.throws(
    () => assertContractorRole({ role: "LABOUR" }),
    (err) => err && err.code === "permission-denied"
  );
  assert.throws(
    () => assertContractorRole({ role: "GUEST" }),
    (err) => err && err.code === "permission-denied"
  );
  assert.throws(
    () => assertContractorRole(undefined),
    (err) => err && err.code === "permission-denied"
  );
});

test("4. Worker phone normalization, masking, anti-scraping limits, and Lucky prompt (dual-role subscription guidance)", () => {
  assert.equal(normalizePhone("98765 43210"), "+919876543210");
  assert.equal(maskPhoneNumber("9876543210"), "+91 ••••••3210");

  const t0 = Date.parse("2026-12-19T10:00:00.000Z");
  const blockedHour = evaluateContactRevealRateLimit({
    hourlyCount: 20,
    hourWindowStartMs: t0,
    dailyCount: 20,
    dayWindowStartMs: t0,
    nowMs: t0 + 10_000,
  });
  assert.equal(blockedHour.allowed, false);
  assert.equal(blockedHour.reason, "hourly_limit_exceeded");

  const blockedDay = evaluateContactRevealRateLimit({
    hourlyCount: 1,
    hourWindowStartMs: t0,
    dailyCount: 60,
    dayWindowStartMs: t0,
    nowMs: t0 + 10_000,
  });
  assert.equal(blockedDay.allowed, false);
  assert.equal(blockedDay.reason, "daily_limit_exceeded");

  const prompt = buildLuckySystemPrompt({ requestedLang: "kn", role: "CONTRACTOR" });
  assert.ok(prompt.startsWith(LUCKY_SYSTEM_PROMPT));
  assert.match(prompt, /completely free and unlocked/i);
  assert.doesNotMatch(prompt, /Rs 99|Rs 49|3-day free trial|BHARATH1629|6363345412/i);

  const trimmed = trimLuckyHistory(
    Array.from({ length: 25 }, (_, i) => ({ role: "user", content: `m${i}` })),
    20
  );
  assert.equal(trimmed.length, 20);

  const budgetBlocked = evaluateLuckyRateLimitAndBudget({
    hourlyCount: 2,
    hourWindowStartMs: t0,
    dailyCount: 40,
    dailyTokens: 59800,
    dayWindowStartMs: t0,
    estimatedInputTokens: 500,
    nowMs: t0 + 1000,
  });
  assert.equal(budgetBlocked.allowed, false);
});

test("5. Existing Contractor unlock migration is idempotent, preserves user data, and resolves only legacy lock/expiry notifications", () => {
  // Locked legacy contractor -> produces unlock patch without deleting any user data
  const patchLocked = buildUnlockPatch({
    role: "CONTRACTOR",
    displayName: "Vikram",
    roleLocked: true,
    contractorUnlocked: false,
    contractorState: "LOCKED",
    plan_source: "NONE",
  });
  assert.ok(patchLocked !== null);
  assert.equal(patchLocked.roleLocked, false);
  assert.equal(patchLocked.contractorUnlocked, true);
  assert.equal(patchLocked.contractorState, "FREE_UNLOCKED");
  assert.equal(patchLocked.plan_source, "FREE");

  // Already-migrated contractor -> returns null (idempotent, no redundant write)
  const patchAlreadyUnlocked = buildUnlockPatch({
    role: "CONTRACTOR",
    roleLocked: false,
    contractorUnlocked: true,
    labourUnlocked: true,
    contractorState: "FREE_UNLOCKED",
    labourState: "FREE_UNLOCKED",
    plan_source: "FREE",
  });
  assert.equal(patchAlreadyUnlocked, null);

  // Existing Labourer -> unlocked too (idempotent once migrated); Guest -> untouched
  const patchLabour = buildUnlockPatch({ role: "LABOUR", roleLocked: false });
  assert.ok(patchLabour !== null);
  assert.equal(patchLabour.labourUnlocked, true);
  assert.equal(patchLabour.labourState, "FREE_UNLOCKED");
  assert.equal(buildUnlockPatch({ role: "GUEST", roleLocked: false }), null);

  // Stale legacy lock & 3-day expiry reminder notifications -> resolved
  assert.equal(
    isStaleLockNotification({
      type: "role",
      resolved: false,
      title: "Contractor role locked",
      body: "Your 3-day trial has ended.",
    }),
    true
  );
  assert.equal(
    isStaleLockNotification({
      type: "role",
      resolved: false,
      title: "Contractor subscription expires in 2 days",
      relatedEntityId: "subscription_expiry_reminder",
    }),
    true
  );

  // Active labour wage payment notifications -> NEVER touched
  assert.equal(
    isStaleLockNotification({
      type: "payment",
      resolved: false,
      title: "Labour payment delayed",
      body: "Payment of ₹4,500 is delayed.",
    }),
    false
  );
});

test("6. Contact reveal authorization checks accepted hire, worker public consent, and managed creator permissions", () => {
  const { canRevealWorkerContact } = require("../lib/workers/revealWorkerPhone");

  // Regular labourer: accepted hire unlocks even if consent flag is false
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c1",
      consentPublicContact: false,
      hasAcceptedHireRequest: true,
    }),
    true
  );

  // Regular labourer: consented contact unlocks for active contractor
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c1",
      consentPublicContact: true,
      hasAcceptedHireRequest: false,
    }),
    true
  );

  // Regular labourer: neither accepted hire nor consent -> denied
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c1",
      consentPublicContact: false,
      hasAcceptedHireRequest: false,
    }),
    false
  );

  // Managed labourer: creator always allowed
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "creator_1",
      creatorUid: "creator_1",
      consentPublicContact: false,
      hasAcceptedHireRequest: false,
    }),
    true
  );

  // Managed labourer: other contractor allowed when contactPublicConsent is true OR hire accepted
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c2",
      creatorUid: "creator_1",
      consentPublicContact: true,
      hasAcceptedHireRequest: false,
    }),
    true
  );
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c2",
      creatorUid: "creator_1",
      consentPublicContact: false,
      hasAcceptedHireRequest: true,
    }),
    true
  );
  assert.equal(
    canRevealWorkerContact({
      contractorUid: "c2",
      creatorUid: "creator_1",
      consentPublicContact: false,
      hasAcceptedHireRequest: false,
    }),
    false
  );
});

test("7. Hire notification triggers route new, accepted, and rejected notifications to the right party", () => {
  const {
    buildDirectHireNotification,
    buildManagedHireNotification,
  } = require("../lib/notifications/hireTrigger");

  const newDirect = buildDirectHireNotification("h1", undefined, {
    contractorId: "c1",
    contractorName: "Vikram",
    labourOwnerUid: "l1",
    labourName: "Ramesh",
    jobTitle: "Plastering",
    offeredDailyWage: 800,
    status: "PENDING",
  });
  assert.equal(newDirect.recipientUid, "l1");
  assert.match(newDirect.title, /New Hire Request/i);

  const acceptedDirect = buildDirectHireNotification(
    "h1",
    { status: "PENDING" },
    {
      contractorId: "c1",
      labourOwnerUid: "l1",
      labourName: "Ramesh",
      jobTitle: "Plastering",
      status: "ACCEPTED",
    }
  );
  assert.equal(acceptedDirect.recipientUid, "c1");
  assert.match(acceptedDirect.body, /chat or call now/i);
  assert.equal(acceptedDirect.actionRoute, "hire_chat:h1");

  const rejectedManaged = buildManagedHireNotification(
    "mp1_c2",
    { status: "PENDING" },
    {
      requesterUid: "c2",
      creatorUid: "c1",
      profileName: "Mahesh",
      status: "REJECTED",
    }
  );
  assert.equal(rejectedManaged.recipientUid, "c2");
  assert.match(rejectedManaged.title, /Rejected/i);
});

test("8. Labour skill & occupation migration backfills safely and is idempotent", () => {
  const {
    buildLabourProfilePatch,
    buildManagedProfilePatch,
  } = require("../scripts/migrateLabourSkillAndOccupations");

  const legacyLabour = buildLabourProfilePatch({ occupation: "Mason" });
  assert.deepEqual(legacyLabour.occupations, ["Mason"]);
  assert.equal(legacyLabour.skillLevel, "");
  assert.equal(legacyLabour.isBusy, false);

  // Already migrated -> null (idempotent)
  assert.equal(
    buildLabourProfilePatch({
      occupation: "Mason",
      occupations: ["Mason", "Plasterer"],
      skillLevel: "Skilled",
      isBusy: false,
      hiredByContractorId: "",
      currentHireRequestId: "",
    }),
    null
  );

  const legacyManaged = buildManagedProfilePatch({ occupation: "Tile Fixer" });
  assert.deepEqual(legacyManaged.occupations, ["Tile Fixer"]);
  assert.equal(legacyManaged.availableForOtherContractors, true);
  assert.equal(legacyManaged.contactPublicConsent, false);
  assert.equal(legacyManaged.isBusy, false);
});



test("13. Wage payment webhook HMAC-SHA256 verification, amount validation, and event-to-status mapping", () => {
  const crypto = require("crypto");
  const {
    mapWageWebhookEventToStatus,
    validateWageAmountPaise,
    verifyRazorpayHmac,
  } = require("../lib/payments/wagePaymentService");

  assert.equal(validateWageAmountPaise(500), 50000);
  assert.equal(validateWageAmountPaise(100000), 10000000);
  assert.throws(() => validateWageAmountPaise(0));
  assert.throws(() => validateWageAmountPaise(250000));

  const secret = "wh_wage_secret_test";
  const body = JSON.stringify({ event: "payment.captured", payload: { payment: { entity: { order_id: "order_123" } } } });
  const sig = crypto.createHmac("sha256", secret).update(body, "utf8").digest("hex");
  assert.equal(verifyRazorpayHmac(body, sig, secret), true);
  assert.equal(verifyRazorpayHmac(body + "x", sig, secret), false);
  assert.equal(verifyRazorpayHmac(body, sig, "wrong"), false);

  assert.equal(mapWageWebhookEventToStatus("payment.captured"), "PAID");
  assert.equal(mapWageWebhookEventToStatus("order.paid"), "PAID");
  assert.equal(mapWageWebhookEventToStatus("payment.failed"), "FAILED");
  assert.equal(mapWageWebhookEventToStatus("refund.processed"), "REFUNDED");
  assert.equal(mapWageWebhookEventToStatus("unknown.event"), null);

  const {
    canTransitionWageStatus,
    isOrderReusable,
    verifyRazorpayPaymentSignature,
  } = require("../lib/payments/wagePaymentService");

  // Checkout payment signature verification (HMAC-SHA256 of orderId|paymentId)
  const keySecret = "rzp_unit_test_secret";
  const checkoutSig = crypto
    .createHmac("sha256", keySecret)
    .update("order_abc|pay_xyz", "utf8")
    .digest("hex");
  assert.equal(verifyRazorpayPaymentSignature("order_abc", "pay_xyz", checkoutSig, keySecret), true);
  assert.equal(verifyRazorpayPaymentSignature("order_abc", "pay_other", checkoutSig, keySecret), false);
  assert.equal(verifyRazorpayPaymentSignature("order_abc", "pay_xyz", "bad", keySecret), false);

  // Strict state machine prevents downgrading PAID -> FAILED or mutating REFUNDED
  assert.equal(canTransitionWageStatus("PENDING", "PAID"), true);
  assert.equal(canTransitionWageStatus("PENDING", "FAILED"), true);
  assert.equal(canTransitionWageStatus("FAILED", "PAID"), true);
  assert.equal(canTransitionWageStatus("PAID", "FAILED"), false);
  assert.equal(canTransitionWageStatus("PAID", "REFUNDED"), true);
  assert.equal(canTransitionWageStatus("REFUNDED", "PAID"), false);
  assert.equal(canTransitionWageStatus("PAID", "PAID"), false);

  // Order reuse window (<10 min, same contractor & exact amount, PENDING)
  const now = Date.parse("2026-12-21T10:00:00.000Z");
  const freshDoc = {
    orderId: "order_fresh",
    status: "PENDING",
    contractorId: "c1",
    amountPaise: 170000,
    createdAt: now - 2 * 60 * 1000,
  };
  assert.equal(isOrderReusable(freshDoc, "c1", 170000, now), true);
  assert.equal(isOrderReusable(freshDoc, "c2", 170000, now), false);
  assert.equal(isOrderReusable(freshDoc, "c1", 180000, now), false);
  assert.equal(isOrderReusable({ ...freshDoc, status: "PAID" }, "c1", 170000, now), false);
  assert.equal(isOrderReusable({ ...freshDoc, createdAt: now - 15 * 60 * 1000 }, "c1", 170000, now), false);
});

test("14. Verified review input validation and atomic average rating calculation", () => {
  const {
    computeUpdatedAverageRating,
    validateReviewInput,
  } = require("../lib/reviews/reviewService");

  const valid = validateReviewInput({ hireId: "hire_1", rating: 5, text: "Great masonry work!" });
  assert.equal(valid.hireId, "hire_1");
  assert.equal(valid.rating, 5);
  assert.throws(() => validateReviewInput({ hireId: "", rating: 5, text: "Bad" }));
  assert.throws(() => validateReviewInput({ hireId: "h1", rating: 6, text: "Bad" }));
  assert.throws(() => validateReviewInput({ hireId: "h1", rating: 0, text: "Bad" }));

  const first = computeUpdatedAverageRating(0, 0, 5);
  assert.equal(first.nextRating, 5.0);
  assert.equal(first.nextCount, 1);

  const second = computeUpdatedAverageRating(5.0, 1, 4);
  assert.equal(second.nextRating, 4.5);
  assert.equal(second.nextCount, 2);

  const third = computeUpdatedAverageRating(4.5, 2, 3);
  assert.equal(third.nextRating, 4.0);
  assert.equal(third.nextCount, 3);
});

test("15. Real-time hire message push notification routing and LAC Lucky prompt branding", () => {
  const { buildHireMessageNotification } = require("../lib/notifications/hireTrigger");
  const { buildLuckySystemPrompt } = require("../lib/lucky/luckyProxy");

  const msgNotif = buildHireMessageNotification("hire_99", "msg_abc", {
    senderUid: "labour_1",
    senderName: "Ramesh",
    recipientUid: "contractor_1",
    text: "I accept, I will reach site by 8 AM.",
  });
  assert.equal(msgNotif.recipientUid, "contractor_1");
  assert.equal(msgNotif.title, "Message from Ramesh");
  assert.equal(msgNotif.actionRoute, "hire_chat:hire_99");
  assert.equal(msgNotif.dedupeId, "fcm_hmsg_msg_abc");

  // Self-messages or blank text must never trigger notifications
  assert.equal(
    buildHireMessageNotification("hire_99", "msg_self", {
      senderUid: "contractor_1",
      recipientUid: "contractor_1",
      text: "Self note",
    }),
    null
  );
  assert.equal(
    buildHireMessageNotification("hire_99", "msg_empty", {
      senderUid: "labour_1",
      recipientUid: "contractor_1",
      text: "   ",
    }),
    null
  );

  // Lucky prompt uses LAC brand name and never old name
  const prompt = buildLuckySystemPrompt("en", "CONTRACTOR");
  assert.match(prompt, /LAC - Labourers-Attendance and Calculator/);
  assert.doesNotMatch(prompt, /TAVORYA/i);
});
