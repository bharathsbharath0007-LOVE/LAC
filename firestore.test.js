const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const LABOUR_UID = "ramesh_labour_1";
const CONTRACTOR_UID = "vikram_contractor_1";
const INTRUDER_UID = "charlie_intruder_9";
const GUEST_UID = "ananya_guest_1";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

const DAY_MS = 24 * 60 * 60 * 1000;
const past = (offsetMs = 2000) => new Date(Date.now() - offsetMs);
const future = (offsetMs = 60000) => new Date(Date.now() + offsetMs);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

function baseUserPayload(uid, role = "LABOUR", ts = past()) {
  return {
    userId: uid,
    role,
    displayName: uid,
    email: `${uid}@gmail.com`,
    mobileNumber: "+919876543210",
    themePreference: "LIGHT",
    languageCode: "en",
    notificationSettings: {
      payments: true,
      role: true,
      offers: true,
      system: true,
    },
    fcmTokens: [],
    profileCompleted: true,
    privacyConsentAccepted: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

function samplePaymentDetails(uid = LABOUR_UID, labourId = "lp_ramesh", consentSubscribed = true) {
  const ts = past();
  return {
    userId: uid,
    labourId,
    mobileNumber: "+919876543210",
    upiId: "ramesh@okaxis",
    consentSubscribedContact: consentSubscribed,
    createdAt: ts,
    updatedAt: ts,
  };
}

async function seedAdminDoc(collectionPath, docId, data) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection(collectionPath).doc(docId).set(data);
  });
}

async function seedAdminSubDoc(parentCol, parentId, subCol, docId, data) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection(parentCol)
      .doc(parentId)
      .collection(subCol)
      .doc(docId)
      .set(data);
  });
}

test("1. Unauthenticated users cannot read or write any collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(LABOUR_UID).get());
  await assertFails(unauth.collection("users").doc(LABOUR_UID).set(baseUserPayload(LABOUR_UID)));
  await assertFails(unauth.collection("users").doc(LABOUR_UID).collection("notifications").doc("n1").get());
  await assertFails(unauth.collection("users").doc(LABOUR_UID).collection("search_history").doc("s1").get());
  await assertFails(unauth.collection("users").doc(LABOUR_UID).collection("lucky_chat").doc("m1").get());
  await assertFails(unauth.collection("trial_claims").doc("phone_abc").get());
  await assertFails(unauth.collection("revenuecat_events").doc("evt_1").get());
  await assertFails(unauth.collection("payments").doc("pay_1").get());
  await assertFails(unauth.collection("payment_details").doc("lp_ramesh").get());
  await assertFails(unauth.collection("labour_profiles").where("consentVisible", "==", true).get());
});

test("2. Users read only their own profile & edit ONLY safe fields (name, theme, language, notifications, FCM tokens)", async () => {
  const userDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  // Create safe initial user document
  await assertSucceeds(userDb.collection("users").doc(LABOUR_UID).set(baseUserPayload(LABOUR_UID, "LABOUR", ts)));

  // Owner can read own profile; intruder cannot read or list users
  await assertSucceeds(userDb.collection("users").doc(LABOUR_UID).get());
  await assertFails(intruderDb.collection("users").doc(LABOUR_UID).get());
  await assertFails(userDb.collection("users").get());
  await assertFails(intruderDb.collection("users").get());

  // Simulate legacy fields still present on an existing migrated user document
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(LABOUR_UID).update({
      contractorState: "FREE_UNLOCKED",
      roleLocked: false,
      contractorUnlocked: true,
      serverUpdatedAt: ts,
    });
  });

  // Owner CAN update safe profile fields even when server-only fields exist on doc
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).update({
      displayName: "Ramesh Kumar",
      themePreference: "DARK",
      languageCode: "hi",
      notificationSettings: {
        payments: true,
        role: true,
        offers: false,
        system: true,
      },
      fcmTokens: ["fcm_token_device_1"],
      updatedAt: past(500),
    })
  );

  // Invalid themePreference or >10 FCM tokens MUST fail
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).update({
      themePreference: "NEON_PINK",
      updatedAt: past(400),
    })
  );
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).update({
      fcmTokens: ["1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"],
      updatedAt: past(400),
    })
  );

  // Intruder cannot update or delete another user's profile
  await assertFails(
    intruderDb.collection("users").doc(LABOUR_UID).update({
      displayName: "Hacked",
      updatedAt: past(300),
    })
  );
  await assertFails(intruderDb.collection("users").doc(LABOUR_UID).delete());
});

test("3. Free unlocked Contractor access: brand-new and legacy Contractors have immediate full access with zero subscription gate while anti-scraping & role isolation hold", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const guestDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const ts = past();

  await assertSucceeds(
    contractorDb.collection("users").doc(CONTRACTOR_UID).set(baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts))
  );
  await assertSucceeds(
    labourDb.collection("users").doc(LABOUR_UID).set(baseUserPayload(LABOUR_UID, "LABOUR", ts))
  );
  await assertSucceeds(
    guestDb.collection("users").doc(GUEST_UID).set(baseUserPayload(GUEST_UID, "GUEST", ts))
  );
  await assertSucceeds(
    labourDb.collection("payment_details").doc("lp_ramesh").set(samplePaymentDetails(LABOUR_UID, "lp_ramesh", true))
  );

  // Client still CANNOT inject legacy server-only fields on users/{uid}
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      contractorAccessUntil: future(90 * DAY_MS),
      updatedAt: past(500),
    })
  );
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      subscriptions: { contractor: { status: "ACTIVE" } },
      updatedAt: past(500),
    })
  );

  // Brand-new Contractor (no subscription or trial timestamp) is IMMEDIATELY UNLOCKED!
  await assertSucceeds(contractorDb.collection("payment_details").doc("lp_ramesh").get());
  await assertSucceeds(
    contractorDb.collection("hire_requests").doc("hire_new_contractor").set({
      contractorId: CONTRACTOR_UID,
      labourId: "lp_ramesh",
      labourOwnerUid: LABOUR_UID,
      senderRole: "CONTRACTOR",
      status: "PENDING",
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
    })
  );

  // Bulk list on payment_details remains DENIED (anti-scraping); Labourer & Guest roles unaffected
  await assertFails(contractorDb.collection("payment_details").where("consentSubscribedContact", "==", true).get());
  await assertSucceeds(labourDb.collection("payment_details").where("userId", "==", LABOUR_UID).get());
  await assertFails(guestDb.collection("payment_details").doc("lp_ramesh").get());

  // Even a legacy Contractor with an expired contractorAccessUntil timestamp stays FULLY UNLOCKED!
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(CONTRACTOR_UID).update({
      contractorAccessUntil: new Date(Date.now() - DAY_MS),
    });
  });
  await assertSucceeds(contractorDb.collection("payment_details").doc("lp_ramesh").get());

  // Contractor with accepted hire offer CAN create & update attendance and attendance_logs
  await seedAdminDoc("hire_requests", "hire_1", {
    contractorId: CONTRACTOR_UID,
    labourId: "lp_ramesh",
    labourOwnerUid: LABOUR_UID,
    status: "ACCEPTED",
    participantUids: [CONTRACTOR_UID, LABOUR_UID],
  });
  await assertSucceeds(
    contractorDb.collection("attendance").doc("att_hire_1").set({
      hireId: "hire_1",
      labourId: "lp_ramesh",
      labourOwnerUid: LABOUR_UID,
      labourName: "Ramesh",
      contractorId: CONTRACTOR_UID,
      contractorName: "Vikram",
      siteName: "Metro Site",
      yearMonth: "2026-12",
      dailyWage: 800,
      overtimeRate: 100,
      dayStatuses: { "18": "PRESENT" },
      dayOvertime: {},
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    contractorDb.collection("attendance_logs").doc("log_1").set({
      attendanceId: "att_hire_1",
      hireId: "hire_1",
      contractorId: CONTRACTOR_UID,
      contractorName: "Vikram",
      labourId: "lp_ramesh",
      labourOwnerUid: LABOUR_UID,
      labourName: "Ramesh",
      yearMonth: "2026-12",
      dayKey: "18",
      oldStatus: "UNMARKED",
      newStatus: "PRESENT",
      oldOvertime: 0,
      newOvertime: 0,
      editorUid: CONTRACTOR_UID,
      editorName: "Vikram",
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
      dismissedByUids: [],
      editedAt: ts,
      updatedAt: ts,
    })
  );

  // Client still cannot spoof future updatedAt or inject arbitrary fields
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      displayName: "Future Spoof",
      updatedAt: future(60000),
    })
  );
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      arbitraryServerFlag: true,
      updatedAt: past(500),
    })
  );
});

test("4. All retired subscription, trial, order, and redeem collections deny ALL client reads & writes", async () => {
  const userDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  await seedAdminDoc("trial_claims", "phone_hash_123", { uid: CONTRACTOR_UID, claimedAt: ts });
  await seedAdminDoc("redeem_codes", "hash_code_1", { active: true, multiUse: true, durationDays: 90 });
  await seedAdminDoc("redeem_code_logs", "log_r1", { uid: CONTRACTOR_UID, redeemedAt: ts });
  await seedAdminDoc("redeem_rate_limits", CONTRACTOR_UID, { attempts: 3, updatedAt: ts });
  await seedAdminDoc("play_purchases", "tok_hash_1", { uid: CONTRACTOR_UID, productId: "tavorya_contractor_3m" });
  await seedAdminDoc("contractor_orders", "TAV_C_1", { uid: CONTRACTOR_UID, amountInr: 49, status: "CREATED", createdAt: ts });

  // Zero client read/write on every retired subscription/trial/redeem collection
  await assertFails(userDb.collection("trial_claims").doc("phone_hash_123").get());
  await assertFails(userDb.collection("trial_claims").doc("phone_hash_123").delete());
  await assertFails(userDb.collection("redeem_codes").doc("hash_code_1").get());
  await assertFails(userDb.collection("redeem_codes").doc("hash_fake").set({ active: true }));
  await assertFails(userDb.collection("redeem_code_logs").doc("log_r1").get());
  await assertFails(userDb.collection("redeem_rate_limits").doc(CONTRACTOR_UID).delete());
  await assertFails(userDb.collection("play_purchases").doc("tok_hash_1").get());
  await assertFails(userDb.collection("contractor_orders").doc("TAV_C_1").get());
  await assertFails(intruderDb.collection("contractor_orders").doc("TAV_C_1").get());
  await assertFails(userDb.collection("contractor_orders").doc("TAV_C_1").update({ status: "UNLOCKED" }));
  await assertFails(userDb.collection("contractor_orders").doc("TAV_C_FAKE").set({ uid: CONTRACTOR_UID, status: "UNLOCKED" }));
});

test("5. Notifications subcollection: owner read/mark isRead/delete ONLY; client CANNOT create or alter showOnHome/resolved", async () => {
  const userDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  // Client CANNOT create notifications directly (must come from Cloud Function routeNotification)
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_client").set({
      type: "role",
      priority: "critical",
      title: "Fake Alert",
      body: "Injected from client",
      isRead: false,
      resolved: false,
      showOnHome: true,
      createdAt: ts,
    })
  );

  // Admin SDK (Cloud Function routeNotification) creates a critical payment notification
  await seedAdminSubDoc("users", LABOUR_UID, "notifications", "n_pay_1", {
    type: "payment",
    priority: "critical",
    title: "Labour payment delayed",
    body: "Payment of ₹4,500 is delayed.",
    isRead: false,
    resolved: false,
    showOnHome: true,
    createdAt: ts,
  });

  // Owner CAN read own notification; intruder CANNOT
  await assertSucceeds(userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").get());
  await assertFails(intruderDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").get());

  // Owner CAN mark isRead = true (with or without updatedAt)
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({
      isRead: true,
    })
  );
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({
      isRead: false,
      updatedAt: past(500),
    })
  );

  // Owner CANNOT tamper with showOnHome, resolved, priority, type, title, or body
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({
      showOnHome: false,
    })
  );
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({
      resolved: true,
    })
  );
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({
      isRead: true,
      title: "Edited title",
    })
  );

  // Intruder CANNOT update or delete owner's notification
  await assertFails(
    intruderDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").update({ isRead: true })
  );
  await assertFails(
    intruderDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").delete()
  );

  // Owner CAN delete own notification
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_pay_1").delete()
  );
});

test("6. Payments & Salary status cannot be written or forged by clients", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  // Seed a server-authoritative payment record
  await seedAdminDoc("payments", "pay_101", {
    contractorId: CONTRACTOR_UID,
    labourOwnerUid: LABOUR_UID,
    amount: 4500,
    currency: "INR",
    status: "delayed",
    participantUids: [CONTRACTOR_UID, LABOUR_UID],
    createdAt: ts,
    updatedAt: ts,
  });

  // Participants can read payment; intruder cannot
  await assertSucceeds(contractorDb.collection("payments").doc("pay_101").get());
  await assertSucceeds(labourDb.collection("payments").doc("pay_101").get());
  await assertFails(intruderDb.collection("payments").doc("pay_101").get());

  // Neither contractor nor labourer can create, update status, or delete /payments/{id}
  await assertFails(
    contractorDb.collection("payments").doc("pay_101").update({
      status: "settled",
      updatedAt: past(500),
    })
  );
  await assertFails(
    contractorDb.collection("payments").doc("pay_fake").set({
      contractorId: CONTRACTOR_UID,
      labourOwnerUid: LABOUR_UID,
      amount: 100,
      currency: "INR",
      status: "settled",
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(contractorDb.collection("payments").doc("pay_101").delete());

  // On /salary_records, client can create with status = PENDING, cannot directly alter status to PAID
  await assertSucceeds(
    contractorDb.collection("salary_records").doc("sal_1").set({
      labourId: "lp_ramesh",
      labourOwnerUid: LABOUR_UID,
      labourName: "Ramesh",
      contractorId: CONTRACTOR_UID,
      contractorName: "Vikram",
      siteName: "Metro Site",
      yearMonth: "2026-12",
      dailyWage: 800,
      daysPresent: 10,
      halfDays: 0,
      overtimeHours: 0,
      overtimeRate: 100,
      bonus: 0,
      advance: 0,
      deductions: 0,
      netPayable: 8000,
      status: "PENDING",
      labourConfirmation: "AWAITING",
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    contractorDb.collection("salary_records").doc("sal_1").update({
      status: "PAID",
      updatedAt: past(400),
    })
  );
  // Labourer CAN submit dispute note without touching status
  await assertSucceeds(
    labourDb.collection("salary_records").doc("sal_1").update({
      labourConfirmation: "DISPUTED",
      disputeNote: "Overtime missing",
      updatedAt: past(300),
    })
  );
});

test("7. Contractor worker contact consent respected: non-consented payment_details remain private even for active Contractors", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const ts = past();

  await seedAdminDoc("users", CONTRACTOR_UID, {
    ...baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
    plan_source: "GATEWAY_UPI",
  });
  await assertSucceeds(
    labourDb.collection("payment_details").doc("lp_private").set(samplePaymentDetails(LABOUR_UID, "lp_private", false))
  );

  // Owner can read own private payment_details; active Contractor cannot read without worker consent
  await assertSucceeds(labourDb.collection("payment_details").doc("lp_private").get());
  await assertFails(contractorDb.collection("payment_details").doc("lp_private").get());

  // Consented payment_details readable by active Contractor
  await assertSucceeds(
    labourDb.collection("payment_details").doc("lp_consented").set(samplePaymentDetails(LABOUR_UID, "lp_consented", true))
  );
  await assertSucceeds(contractorDb.collection("payment_details").doc("lp_consented").get());
});

test("8. Owner-scoped search_history and lucky_chat subcollections", async () => {
  const userDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  // Owner writes search_history and lucky_chat
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).collection("search_history").doc("s1").set({
      query: "plumber near indiranagar",
      category: "service",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    userDb.collection("users").doc(LABOUR_UID).collection("lucky_chat").doc("m1").set({
      sender: "user",
      text: "Why is my contractor role locked?",
      languageCode: "en",
      createdAt: ts,
    })
  );

  // Intruder cannot read or write either subcollection
  await assertFails(intruderDb.collection("users").doc(LABOUR_UID).collection("search_history").doc("s1").get());
  await assertFails(intruderDb.collection("users").doc(LABOUR_UID).collection("lucky_chat").doc("m1").get());

  // lucky_chat messages are immutable (no update), owner can delete
  await assertFails(
    userDb.collection("users").doc(LABOUR_UID).collection("lucky_chat").doc("m1").update({
      text: "Altered history",
    })
  );
  await assertSucceeds(userDb.collection("users").doc(LABOUR_UID).collection("lucky_chat").doc("m1").delete());
  await assertSucceeds(userDb.collection("users").doc(LABOUR_UID).collection("search_history").doc("s1").delete());
});

test("9. Guest problem posts: private contact hidden until accepted, helper marks Work Done only, Guest-only Solved + 7-day deleteAfterAt + manual delete notifies helper", async () => {
  const guestDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  // Seed active roles (Guest is always free; Labourer needs active labourAccessUntil for problem_posts)
  await seedAdminDoc("users", GUEST_UID, baseUserPayload(GUEST_UID, "GUEST", ts));
  await seedAdminDoc("users", LABOUR_UID, {
    ...baseUserPayload(LABOUR_UID, "LABOUR", ts),
    labourAccessUntil: future(3 * DAY_MS),
  });
  await seedAdminDoc("users", CONTRACTOR_UID, {
    ...baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
  });

  // Guest CANNOT put phone number directly on public problem_posts doc
  await assertFails(
    guestDb.collection("problem_posts").doc("p_leak").set({
      guestId: GUEST_UID,
      guestName: "Ananya",
      guestPhone: "+919876543210",
      title: "Leaking kitchen sink",
      description: "Need plumber to fix kitchen tap.",
      category: "Plumbing",
      location: "Indiranagar, Bengaluru",
      preferredDate: "2026-12-20",
      urgency: "URGENT",
      status: "OPEN",
      mediaCount: 0,
      coverMediaUri: "",
      coverMediaType: "",
      requestCount: 0,
      acceptedLabourId: "",
      acceptedLabourName: "",
      acceptedLabourPhone: "",
      workDoneRequested: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Guest creates problem_posts/p1 + private_contact/guest in one atomic batch
  const createBatch = guestDb.batch();
  const postRef = guestDb.collection("problem_posts").doc("p1");
  const privateRef = postRef.collection("private_contact").doc("guest");
  createBatch.set(postRef, {
    guestId: GUEST_UID,
    guestName: "Ananya",
    guestPhone: "",
    title: "Leaking kitchen sink",
    description: "Need plumber to fix kitchen tap.",
    category: "Plumbing",
    location: "Indiranagar, Bengaluru",
    preferredDate: "2026-12-20",
    urgency: "URGENT",
    status: "OPEN",
    mediaCount: 0,
    coverMediaUri: "",
    coverMediaType: "",
    requestCount: 0,
    acceptedLabourId: "",
    acceptedLabourName: "",
    acceptedLabourPhone: "",
    workDoneRequested: false,
    createdAt: ts,
    updatedAt: ts,
  });
  createBatch.set(privateRef, {
    postId: "p1",
    guestId: GUEST_UID,
    guestPhone: "+919876543210",
    guestFullAddress: "Flat 402, 100ft Road, Indiranagar, Bengaluru",
    updatedAt: ts,
  });
  await assertSucceeds(createBatch.commit());

  // Guest owner can read private_contact; Labourer, Contractor, and Intruder are DENIED before acceptance
  await assertSucceeds(guestDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());
  await assertFails(labourDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());
  await assertFails(contractorDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());
  await assertFails(intruderDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());

  // Intruder CANNOT notify guest on an OPEN post before any offer
  await assertFails(
    intruderDb.collection("users").doc(GUEST_UID).collection("notifications").doc("n_spam").set({
      type: "system",
      priority: "normal",
      title: "Spam",
      body: "Fake notification",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: false,
      isRead: false,
      resolved: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Labourer CANNOT force IN_PROGRESS without Guest acceptance
  await assertFails(
    labourDb.collection("problem_posts").doc("p1").update({
      status: "IN_PROGRESS",
      acceptedLabourId: LABOUR_UID,
      acceptedLabourName: "Ramesh Plumber",
      acceptedLabourPhone: "+919876543211",
      updatedAt: past(600),
    })
  );

  // Labourer offers to help (status -> REQUESTED, requestCount -> 1) and notifies Guest
  await assertSucceeds(
    labourDb.collection("problem_posts").doc("p1").update({
      status: "REQUESTED",
      requestCount: 1,
      updatedAt: past(550),
    })
  );
  await assertSucceeds(
    labourDb.collection("users").doc(GUEST_UID).collection("notifications").doc("n_offer").set({
      type: "system",
      priority: "normal",
      title: "New offer to help",
      body: "Ramesh Plumber offered to help with \"Leaking kitchen sink\".",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: false,
      isRead: false,
      resolved: false,
      createdAt: past(500),
      updatedAt: past(500),
    })
  );

  // Still DENIED reading private contact until Guest explicitly accepts
  await assertFails(labourDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());

  // Guest accepts Labourer -> IN_PROGRESS and notifies Labourer
  await assertSucceeds(
    guestDb.collection("problem_posts").doc("p1").update({
      status: "IN_PROGRESS",
      acceptedLabourId: LABOUR_UID,
      acceptedLabourName: "Ramesh Plumber",
      acceptedLabourPhone: "+919876543211",
      workDoneRequested: false,
      updatedAt: past(450),
    })
  );
  await assertSucceeds(
    guestDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_accepted").set({
      type: "system",
      priority: "normal",
      title: "Your offer was accepted!",
      body: "Ananya accepted you for \"Leaking kitchen sink\".",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: false,
      isRead: false,
      resolved: false,
      createdAt: past(400),
      updatedAt: past(400),
    })
  );

  // NOW accepted Labourer CAN read private_contact (phone & full address), while other Contractor/Intruder remain DENIED!
  await assertSucceeds(labourDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());
  await assertFails(contractorDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());
  await assertFails(intruderDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());

  // Accepted Labourer CANNOT directly mark status = SOLVED!
  await assertFails(
    labourDb.collection("problem_posts").doc("p1").update({
      status: "SOLVED",
      updatedAt: past(350),
    })
  );

  // Accepted Labourer CAN tap "Work done" (workDoneRequested = true) and notify Guest to confirm
  await assertSucceeds(
    labourDb.collection("problem_posts").doc("p1").update({
      workDoneRequested: true,
      workDoneRequestedAt: past(300),
      updatedAt: past(300),
    })
  );
  await assertSucceeds(
    labourDb.collection("users").doc(GUEST_UID).collection("notifications").doc("n_work_done").set({
      type: "system",
      priority: "normal",
      title: "Work done — please confirm",
      body: "Ramesh Plumber marked work done on \"Leaking kitchen sink\".",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: false,
      isRead: false,
      resolved: false,
      createdAt: past(280),
      updatedAt: past(280),
    })
  );

  // Solver CANNOT spoof critical or showOnHome notifications
  await assertFails(
    labourDb.collection("users").doc(GUEST_UID).collection("notifications").doc("n_spoof").set({
      type: "system",
      priority: "critical",
      title: "Fake critical",
      body: "Blocked",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: true,
      isRead: false,
      resolved: false,
      createdAt: past(260),
      updatedAt: past(260),
    })
  );

  // Guest can notify accepted helper before manually deleting their problem
  await assertSucceeds(
    guestDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("n_deleted").set({
      type: "system",
      priority: "normal",
      title: "Guest deleted a problem",
      body: "Ananya deleted \"Leaking kitchen sink\".",
      actionLabel: "View Problem",
      actionRoute: "problem:p1",
      showOnHome: false,
      isRead: false,
      resolved: false,
      createdAt: past(240),
      updatedAt: past(240),
    })
  );

  // ONLY Guest can mark status = SOLVED (with solvedAt + 7-day deleteAfterAt)
  await assertSucceeds(
    guestDb.collection("problem_posts").doc("p1").update({
      status: "SOLVED",
      workDoneRequested: false,
      solvedAt: past(200),
      deleteAfterAt: future(7 * DAY_MS),
      updatedAt: past(200),
    })
  );

  // Once SOLVED, accepted helper can no longer read private_contact
  await assertFails(labourDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").get());

  // Only Guest owner can delete private_contact and problem post
  await assertFails(labourDb.collection("problem_posts").doc("p1").delete());
  await assertFails(labourDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest").delete());
  const delBatch = guestDb.batch();
  delBatch.delete(guestDb.collection("problem_posts").doc("p1").collection("private_contact").doc("guest"));
  delBatch.delete(guestDb.collection("problem_posts").doc("p1"));
  await assertSucceeds(delBatch.commit());
});

test("10. Remote config (zero client admin privileges) and labourer self-attendance check-in", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const formerAdminDb = testEnv
    .authenticatedContext("former_admin_uid", {
      email: "bharathsbharath0007@gmail.com",
      email_verified: true,
    })
    .firestore();
  const ts = past();

  // No client (including former admin email) can write app_remote_config
  await assertFails(
    labourDb.collection("app_remote_config").doc("live").set({
      latestVersionCode: 99,
      maintenanceMode: true,
      updatedAt: ts,
    })
  );
  await assertFails(
    formerAdminDb.collection("app_remote_config").doc("live").set({
      latestVersionCode: 99,
      maintenanceMode: true,
      updatedAt: ts,
    })
  );

  // Seed via Admin SDK (server-managed)
  await seedAdminDoc("app_remote_config", "live", {
    latestVersionCode: 2,
    latestVersionName: "2.0",
    minSupportedVersionCode: 1,
    maintenanceMode: false,
    updatedAt: ts,
  });

  // Pre-auth client can read app_remote_config/live
  await assertSucceeds(unauthDb.collection("app_remote_config").doc("live").get());

  // Labourer CAN create & update own self check-in attendance sheet (hireId == "")
  await assertSucceeds(
    labourDb.collection("attendance").doc("att_self_ramesh_2026-12").set({
      hireId: "",
      labourId: "u_" + LABOUR_UID,
      labourOwnerUid: LABOUR_UID,
      labourName: "Ramesh",
      contractorId: LABOUR_UID,
      contractorName: "",
      siteName: "Indiranagar Site",
      yearMonth: "2026-12",
      dailyWage: 800,
      overtimeRate: 100,
      dayStatuses: { "16": "PRESENT" },
      dayOvertime: {},
      dayCheckIns: { "16": "08:30 AM" },
      dayCheckOuts: {},
      daySites: { "16": "Indiranagar Site" },
      participantUids: [LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    labourDb.collection("attendance").doc("att_self_ramesh_2026-12").update({
      dayCheckOuts: { "16": "05:30 PM" },
      updatedAt: past(500),
    })
  );
});

test("11. Anti-scraping contact_reveal_logs, contact_reveal_rate_limits, and lucky_usage have ZERO client access", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const ts = past();

  await seedAdminDoc("contact_reveal_logs", "log_1", {
    contractorUid: CONTRACTOR_UID,
    labourId: "lp_ramesh",
    revealedAt: ts,
  });
  await seedAdminDoc("contact_reveal_rate_limits", CONTRACTOR_UID, {
    hourlyCount: 20,
    dailyCount: 20,
    updatedAt: ts,
  });
  await seedAdminDoc("lucky_usage", CONTRACTOR_UID, {
    hourlyCount: 30,
    dailyTokens: 60000,
    updatedAt: ts,
  });

  await assertFails(contractorDb.collection("contact_reveal_logs").doc("log_1").get());
  await assertFails(contractorDb.collection("contact_reveal_logs").doc("log_2").set({ contractorUid: CONTRACTOR_UID }));
  await assertFails(contractorDb.collection("contact_reveal_rate_limits").doc(CONTRACTOR_UID).get());
  await assertFails(contractorDb.collection("contact_reveal_rate_limits").doc(CONTRACTOR_UID).delete());
  await assertFails(contractorDb.collection("lucky_usage").doc(CONTRACTOR_UID).get());
  await assertFails(contractorDb.collection("lucky_usage").doc(CONTRACTOR_UID).update({ dailyTokens: 0 }));
});

test("12. Hardened work_posts, job_join_requests, and platform_transactions enforce schema & role transitions", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const ts = past();

  await seedAdminDoc("users", CONTRACTOR_UID, {
    userId: CONTRACTOR_UID,
    role: "CONTRACTOR",
    contractorAccessUntil: future(30 * DAY_MS),
    plan_source: "PLAY_BILLING",
    createdAt: ts,
    updatedAt: ts,
  });
  await seedAdminDoc("users", LABOUR_UID, {
    userId: LABOUR_UID,
    role: "LABOUR",
    createdAt: ts,
    updatedAt: ts,
  });

  // Labourer CANNOT create a contractor work post
  await assertFails(
    labourDb.collection("work_posts").doc("wp_bad_role").set({
      contractorId: LABOUR_UID,
      contractorName: "Ramesh",
      contractorPhone: "9876543210",
      title: "Unauthorized Post",
      workType: "Mason",
      description: "Test",
      location: "Bengaluru",
      sitePhotos: [],
      dailyWage: 800,
      workersNeeded: 2,
      startDate: "2026-12-20",
      durationDays: 5,
      workingHours: "8 hours",
      safetyFacilities: [],
      status: "OPEN",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Contractor CANNOT create a work post with negative dailyWage
  await assertFails(
    contractorDb.collection("work_posts").doc("wp_bad_wage").set({
      contractorId: CONTRACTOR_UID,
      contractorName: "Vikram",
      contractorPhone: "9876543211",
      title: "Bad Wage",
      workType: "Mason",
      description: "Test",
      location: "Bengaluru",
      sitePhotos: [],
      dailyWage: -100,
      workersNeeded: 2,
      startDate: "2026-12-20",
      durationDays: 5,
      workingHours: "8 hours",
      safetyFacilities: [],
      status: "OPEN",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Contractor CAN create a valid work post
  await assertSucceeds(
    contractorDb.collection("work_posts").doc("wp_ok").set({
      contractorId: CONTRACTOR_UID,
      contractorName: "Vikram",
      contractorPhone: "9876543211",
      title: "Metro Pillar Masonry",
      workType: "Mason",
      description: "Experienced masons needed",
      location: "Bengaluru",
      sitePhotos: [],
      dailyWage: 900,
      workersNeeded: 3,
      startDate: "2026-12-20",
      durationDays: 7,
      workingHours: "8 hours",
      safetyFacilities: ["Helmet"],
      status: "OPEN",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Labourer CAN apply to join a job post with status PENDING
  await assertSucceeds(
    labourDb.collection("job_join_requests").doc("jr_1").set({
      postId: "wp_ok",
      postTitle: "Metro Pillar Masonry",
      labourId: LABOUR_UID,
      labourName: "Ramesh",
      labourPhone: "9876543210",
      contractorId: CONTRACTOR_UID,
      status: "PENDING",
      createdAt: ts,
    })
  );

  // Labourer CANNOT self-accept their own job application
  await assertFails(
    labourDb.collection("job_join_requests").doc("jr_1").update({
      status: "ACCEPTED",
    })
  );

  // Contractor CAN accept the job application
  await assertSucceeds(
    contractorDb.collection("job_join_requests").doc("jr_1").update({
      status: "ACCEPTED",
    })
  );

  // Platform transactions reject negative amounts and self-transfers
  await assertFails(
    contractorDb.collection("platform_transactions").doc("tx_bad_amt").set({
      transactionId: "tx_1",
      payerId: CONTRACTOR_UID,
      payerName: "Vikram",
      receiverId: LABOUR_UID,
      receiverName: "Ramesh",
      jobId: "wp_ok",
      jobTitle: "Metro Pillar Masonry",
      amount: -500,
      method: "UPI",
      status: "PAID",
      createdAt: ts,
    })
  );
  await assertFails(
    contractorDb.collection("platform_transactions").doc("tx_self").set({
      transactionId: "tx_2",
      payerId: CONTRACTOR_UID,
      payerName: "Vikram",
      receiverId: CONTRACTOR_UID,
      receiverName: "Vikram",
      jobId: "wp_ok",
      jobTitle: "Metro Pillar Masonry",
      amount: 1000,
      method: "UPI",
      status: "PAID",
      createdAt: ts,
    })
  );
  await assertSucceeds(
    contractorDb.collection("platform_transactions").doc("tx_ok").set({
      transactionId: "tx_3",
      payerId: CONTRACTOR_UID,
      payerName: "Vikram",
      receiverId: LABOUR_UID,
      receiverName: "Ramesh",
      jobId: "wp_ok",
      jobTitle: "Metro Pillar Masonry",
      amount: 900,
      method: "UPI",
      status: "PAID",
      createdAt: ts,
    })
  );
});

test("13. First-time labourer profile + payment_details save succeeds cleanly, and redeem_codes claim subcollections deny all client access", async () => {
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();
  const ownLabourId = `u_${LABOUR_UID}`;

  // Brand-new labourer reading their non-existent payment_details/u_{uid} MUST succeed (regression test for Bug 1)
  await assertSucceeds(labourDb.collection("payment_details").doc(ownLabourId).get());
  // Intruder reading another user's non-existent payment_details/u_{uid} MUST fail
  await assertFails(intruderDb.collection("payment_details").doc(ownLabourId).get());

  // First-time labourer atomic batch saving labour_profiles + payment_details + users/{uid}
  const batch = labourDb.batch();
  batch.set(labourDb.collection("labour_profiles").doc(ownLabourId), {
    userId: LABOUR_UID,
    fullName: "Ramesh Kumar",
    photoUri: "",
    dateOfBirth: "1995-04-12",
    age: 31,
    gender: "MALE",
    occupation: "Mason",
    experienceYears: 6,
    education: "10th",
    languages: ["Hindi", "Kannada"],
    fullAddress: "12 MG Road, Indiranagar",
    village: "Indiranagar",
    district: "Bengaluru Urban",
    state: "Karnataka",
    pincode: "560038",
    latitude: 12.97,
    longitude: 77.64,
    expectedDailyWage: 850,
    workTimings: "8:00 AM - 5:00 PM",
    availableForWork: true,
    consentVisible: true,
    rating: 0,
    ratingCount: 0,
    sampleRecord: false,
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(labourDb.collection("payment_details").doc(ownLabourId), {
    userId: LABOUR_UID,
    labourId: ownLabourId,
    mobileNumber: "9876543210",
    upiId: "ramesh@okaxis",
    consentSubscribedContact: true,
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(labourDb.collection("users").doc(LABOUR_UID), baseUserPayload(LABOUR_UID, "LABOUR", ts));
  await assertSucceeds(batch.commit());

  // Server-only redeem_codes/{hash}/claims and phone_claims have ZERO client access
  await seedAdminDoc("redeem_codes", "hash_100_offer", { active: true, maxUses: 100, usedCount: 1 });
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("redeem_codes").doc("hash_100_offer").collection("claims").doc(LABOUR_UID).set({ uid: LABOUR_UID });
    await ctx.firestore().collection("redeem_codes").doc("hash_100_offer").collection("phone_claims").doc("ph_1").set({ uid: LABOUR_UID });
  });
  await assertFails(labourDb.collection("redeem_codes").doc("hash_100_offer").collection("claims").doc(LABOUR_UID).get());
  await assertFails(labourDb.collection("redeem_codes").doc("hash_100_offer").collection("claims").doc(LABOUR_UID).delete());
  await assertFails(labourDb.collection("redeem_codes").doc("hash_100_offer").collection("phone_claims").doc("ph_1").get());
  await assertFails(labourDb.collection("redeem_codes").doc("hash_100_offer").collection("phone_claims").doc("ph_1").set({ uid: LABOUR_UID }));
});

test("14. Retired subscription collections (orders, subscription_plans, trials, processedEvents, redeemCodes) deny ALL client access", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  await assertSucceeds(
    contractorDb.collection("users").doc(CONTRACTOR_UID).set(baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts))
  );

  // Client CANNOT inject arbitrary subscription map on users/{uid}
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      subscription: {
        entitlement: "contractor_pro",
        status: "active",
        planId: "yearly",
        expiresAt: future(365 * DAY_MS),
      },
      updatedAt: past(500),
    })
  );

  // Seed legacy subscription docs via Admin SDK
  await seedAdminDoc("trials", "phone_hash_x", { uid: CONTRACTOR_UID, createdAt: ts });
  await seedAdminDoc("processedEvents", "pp_evt_1", { event: "checkout.order.completed", processedAt: ts });
  await seedAdminDoc("orders", "order_pp_1", {
    uid: CONTRACTOR_UID,
    planId: "monthly",
    amountInr: 49,
    status: "PAID",
    createdAt: ts,
  });
  await seedAdminDoc("subscription_plans", "monthly", {
    planId: "monthly",
    name: "Monthly Plan",
    amountInr: 49,
    active: false,
  });
  await seedAdminDoc("redeemCodes", "TEST_CODE_99", {
    code: "TEST_CODE_99",
    active: false,
    maxUses: 100,
    usedCount: 0,
  });

  // Zero client reads or writes across all retired collections
  await assertFails(contractorDb.collection("trials").doc("phone_hash_x").get());
  await assertFails(contractorDb.collection("trials").doc("phone_hash_x").delete());
  await assertFails(contractorDb.collection("processedEvents").doc("pp_evt_1").get());
  await assertFails(contractorDb.collection("processedEvents").doc("pp_evt_2").set({ ok: true }));
  await assertFails(contractorDb.collection("orders").doc("order_pp_1").get());
  await assertFails(intruderDb.collection("orders").doc("order_pp_1").get());
  await assertFails(contractorDb.collection("orders").doc("order_pp_1").update({ status: "PAID" }));
  await assertFails(contractorDb.collection("orders").doc("order_fake").set({ uid: CONTRACTOR_UID, status: "PAID" }));
  await assertFails(contractorDb.collection("subscription_plans").doc("monthly").get());
  await assertFails(contractorDb.collection("subscription_plans").doc("monthly").update({ amountInr: 1 }));
  await assertFails(contractorDb.collection("redeemCodes").doc("TEST_CODE_99").get());
  await assertFails(contractorDb.collection("redeemCodes").doc("TEST_CODE_99").set({ active: true }));
  await assertFails(
    contractorDb.collection("redeemCodes").doc("TEST_CODE_99").collection("claims").doc(CONTRACTOR_UID).get()
  );
  await assertFails(
    contractorDb.collection("redeemCodes").doc("TEST_CODE_99").collection("claims").doc(CONTRACTOR_UID).set({ uid: CONTRACTOR_UID })
  );
});

test("15. Managed laborProfiles: requires active Contractor access, blocks non-Contractors, enforces age >= 18 & permissionConfirmed & private contact consent", async () => {
  const creatorUid = CONTRACTOR_UID;
  const otherContractorUid = "suresh_contractor_2";
  const creatorDb = testEnv.authenticatedContext(creatorUid).firestore();
  const otherDb = testEnv.authenticatedContext(otherContractorUid).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const ts = past();

  // Seed active Contractors with future server-verified contractorAccessUntil
  await seedAdminDoc("users", creatorUid, {
    ...baseUserPayload(creatorUid, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
  });
  await seedAdminDoc("users", otherContractorUid, {
    ...baseUserPayload(otherContractorUid, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
  });
  await seedAdminDoc("users", LABOUR_UID, baseUserPayload(LABOUR_UID, "LABOUR", ts));

  const phoneHash64 = "a".repeat(64);
  const validProfileDoc = {
    name: "Mahesh Mason",
    age: 28,
    occupation: "Mason",
    thumbnail: "data:image/jpeg;base64,/9j/4AAQ",
    badge: "Added by contractor",
    createdBy: creatorUid,
    creatorName: "Vikram",
    isManaged: true,
    claimedByUid: "",
    phoneHash: phoneHash64,
    permissionConfirmed: true,
    createdAt: ts,
    updatedAt: ts,
  };

  // Non-contractor (LABOUR) STILL cannot create a managed laborProfile
  await assertFails(
    labourDb.collection("laborProfiles").doc("mp_labour_blocked").set({
      ...validProfileDoc,
      createdBy: LABOUR_UID,
    })
  );

  // Under-18 worker MUST be rejected
  await assertFails(
    creatorDb.collection("laborProfiles").doc("mp_underage").set({
      ...validProfileDoc,
      age: 17,
    })
  );

  // Missing permissionConfirmed MUST be rejected
  await assertFails(
    creatorDb.collection("laborProfiles").doc("mp_noperm").set({
      ...validProfileDoc,
      permissionConfirmed: false,
    })
  );

  // Active contractor creates laborProfile + media/photo + private/contact + laborProfilePhones atomically
  const batch = creatorDb.batch();
  batch.set(creatorDb.collection("laborProfilePhones").doc(phoneHash64), {
    createdBy: creatorUid,
    profileId: "mp_1",
    claimedByUid: "",
    createdAt: ts,
  });
  batch.set(creatorDb.collection("laborProfiles").doc("mp_1"), validProfileDoc);
  batch.set(creatorDb.collection("laborProfiles").doc("mp_1").collection("media").doc("photo"), {
    createdBy: creatorUid,
    photoDataUrl: "data:image/jpeg;base64,/9j/4AAQ",
    updatedAt: ts,
  });
  batch.set(creatorDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact"), {
    createdBy: creatorUid,
    mobile: "+919876500001",
    upiId: "mahesh@ybl",
    updatedAt: ts,
  });
  await assertSucceeds(batch.commit());

  // Duplicate phone registration MUST fail (already exists)
  await assertFails(
    otherDb.collection("laborProfilePhones").doc(phoneHash64).set({
      createdBy: otherContractorUid,
      profileId: "mp_dup",
      claimedByUid: "",
      createdAt: ts,
    })
  );

  // Public card & photo readable by other contractors; edit/delete DENIED to non-creator
  await assertSucceeds(otherDb.collection("laborProfiles").doc("mp_1").get());
  await assertSucceeds(otherDb.collection("laborProfiles").doc("mp_1").collection("media").doc("photo").get());
  await assertFails(otherDb.collection("laborProfiles").doc("mp_1").update({ name: "Hijacked", updatedAt: past(500) }));
  await assertFails(otherDb.collection("laborProfiles").doc("mp_1").delete());

  // Private contact readable by creator, DENIED to other contractor & random labourer before CONFIRMED hireRequest
  await assertSucceeds(creatorDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());
  await assertFails(otherDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());
  await assertFails(labourDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());

  // Other active contractor submits PENDING hireRequest -> private contact STILL DENIED!
  const hireReqId = `mp_1_${otherContractorUid}`;
  await assertSucceeds(
    otherDb.collection("hireRequests").doc(hireReqId).set({
      profileId: "mp_1",
      profileName: "Mahesh Mason",
      creatorUid,
      requesterUid: otherContractorUid,
      requesterName: "Suresh",
      message: "Need mason for 5 days",
      status: "PENDING",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(otherDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());

  // Requester CANNOT self-confirm their own hireRequest!
  await assertFails(
    otherDb.collection("hireRequests").doc(hireReqId).update({
      status: "CONFIRMED",
      updatedAt: past(400),
    })
  );

  // Creator confirms hireRequest -> NOW other contractor CAN read private/contact!
  await assertSucceeds(
    creatorDb.collection("hireRequests").doc(hireReqId).update({
      status: "CONFIRMED",
      updatedAt: past(300),
    })
  );
  await assertSucceeds(otherDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());
  // Random labourer STILL cannot read private/contact
  await assertFails(labourDb.collection("laborProfiles").doc("mp_1").collection("private").doc("contact").get());
});

test("16. New hire flow (ACCEPTED/REJECTED), atomic notifications, managed worker contactPublicConsent & occupations/skillLevel", async () => {
  const creatorUid = CONTRACTOR_UID;
  const otherContractorUid = "contractor_new_2";
  const creatorDb = testEnv.authenticatedContext(creatorUid).firestore();
  const otherDb = testEnv.authenticatedContext(otherContractorUid).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const ts = past();

  await seedAdminDoc("users", creatorUid, {
    ...baseUserPayload(creatorUid, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
  });
  await seedAdminDoc("users", otherContractorUid, {
    ...baseUserPayload(otherContractorUid, "CONTRACTOR", ts),
    contractorAccessUntil: future(30 * DAY_MS),
  });
  await seedAdminDoc("users", LABOUR_UID, baseUserPayload(LABOUR_UID, "LABOUR", ts));

  // 1. Direct hire_requests supports REJECTED status + atomic notification
  await seedAdminDoc("labour_profiles", "lp_direct_1", {
    userId: LABOUR_UID,
    fullName: "Ramesh",
    age: 26,
    occupation: "Mason",
    occupations: ["Mason", "Plasterer"],
    skillLevel: "Skilled",
    consentVisible: true,
    sampleRecord: false,
    isBusy: false,
    hiredByContractorId: "",
    currentHireRequestId: "",
    createdAt: ts,
    updatedAt: ts,
  });

  const hireBatch = creatorDb.batch();
  hireBatch.set(creatorDb.collection("hire_requests").doc("hire_atomic_1"), {
    contractorId: creatorUid,
    contractorName: "Vikram",
    senderRole: "CONTRACTOR",
    jobTitle: "Plastering",
    labourId: "lp_direct_1",
    labourOwnerUid: LABOUR_UID,
    labourName: "Ramesh",
    offeredDailyWage: 850,
    startDate: "2026-12-26",
    status: "PENDING",
    participantUids: [creatorUid, LABOUR_UID],
    idempotencyKey: "key_atomic_1",
    createdAt: ts,
    updatedAt: ts,
  });
  hireBatch.set(
    creatorDb.collection("users").doc(LABOUR_UID).collection("notifications").doc("hire_hire_atomic_1"),
    {
      title: "New Hire Request",
      body: "Vikram sent a hire request.",
      type: "HIRE_REQUEST_NEW",
      targetRole: "LABOUR",
      actorUid: creatorUid,
      referenceId: "hire_atomic_1",
      isRead: false,
      createdAt: ts,
    }
  );
  await assertSucceeds(hireBatch.commit());

  // Labourer rejects using REJECTED status + notifies contractor atomically
  const rejectBatch = labourDb.batch();
  rejectBatch.update(labourDb.collection("hire_requests").doc("hire_atomic_1"), {
    status: "REJECTED",
    updatedAt: past(500),
  });
  rejectBatch.set(
    labourDb.collection("users").doc(creatorUid).collection("notifications").doc("hire_resp_hire_atomic_1"),
    {
      title: "Hire Request Rejected",
      body: "Ramesh rejected your hire request.",
      type: "HIRE_REQUEST_REJECTED",
      targetRole: "CONTRACTOR",
      actorUid: LABOUR_UID,
      referenceId: "hire_atomic_1",
      isRead: false,
      createdAt: past(500),
    }
  );
  await assertSucceeds(rejectBatch.commit());

  // 2. Managed laborProfile with new fields + contactPublicConsent = true
  const phoneHash = "b".repeat(64);
  const managedBatch = creatorDb.batch();
  managedBatch.set(creatorDb.collection("laborProfiles").doc("mp_consent"), {
    name: "Kiran Welder",
    age: 29,
    occupation: "Welder",
    occupations: ["Welder", "Fabricator / Grills Worker"],
    skillLevel: "Skilled",
    thumbnail: "",
    badge: "Added by contractor",
    createdBy: creatorUid,
    creatorName: "Vikram",
    isManaged: true,
    claimedByUid: "",
    phoneHash,
    permissionConfirmed: true,
    availableForOtherContractors: true,
    contactPublicConsent: true,
    isBusy: false,
    hiredByContractorId: "",
    hiredByContractorName: "",
    currentHireRequestId: "",
    dailyWage: 900,
    location: "Bengaluru",
    createdAt: ts,
    updatedAt: ts,
  });
  managedBatch.set(creatorDb.collection("laborProfiles").doc("mp_consent").collection("private").doc("contact"), {
    createdBy: creatorUid,
    mobile: "9876500099",
    upiId: "kiran@ybl",
    updatedAt: ts,
  });
  await assertSucceeds(managedBatch.commit());

  // Because contactPublicConsent == true, other Contractor CAN read private/contact directly
  await assertSucceeds(otherDb.collection("laborProfiles").doc("mp_consent").collection("private").doc("contact").get());
  // Labourer (non-contractor) STILL cannot read private/contact
  await assertFails(labourDb.collection("laborProfiles").doc("mp_consent").collection("private").doc("contact").get());

  // Creator toggles contactPublicConsent OFF -> other Contractor immediately DENIED again!
  await assertSucceeds(
    creatorDb.collection("laborProfiles").doc("mp_consent").update({
      contactPublicConsent: false,
      updatedAt: past(400),
    })
  );
  await assertFails(otherDb.collection("laborProfiles").doc("mp_consent").collection("private").doc("contact").get());

  // Other Contractor sends managed hireRequest + creator responds ACCEPTED -> contact unlocks!
  const mHireId = `mp_consent_${otherContractorUid}`;
  await assertSucceeds(
    otherDb.collection("hireRequests").doc(mHireId).set({
      profileId: "mp_consent",
      profileName: "Kiran Welder",
      requesterUid: otherContractorUid,
      requesterName: "Suresh",
      creatorUid,
      message: "Need welder",
      offeredDailyWage: 950,
      startDate: "2026-12-27",
      idempotencyKey: "managed_hire:mp_consent:c2",
      status: "PENDING",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    creatorDb.collection("hireRequests").doc(mHireId).update({
      status: "ACCEPTED",
      updatedAt: past(300),
    })
  );
  await assertSucceeds(otherDb.collection("laborProfiles").doc("mp_consent").collection("private").doc("contact").get());

  // Conflict notification for busy managed worker allowed for active contractor
  await assertSucceeds(
    otherDb.collection("users").doc(creatorUid).collection("notifications").doc("conflict_mp_consent").set({
      title: "Booking Conflict: Kiran Welder",
      body: "Suresh tried to hire Kiran Welder while Busy.",
      type: "HIRE_CONFLICT_BUSY",
      targetRole: "CONTRACTOR",
      actorUid: otherContractorUid,
      referenceId: "mp_consent",
      isRead: false,
      createdAt: past(200),
    })
  );
});

test("17. Contractor and Labour roles are completely free and unlocked (even without timestamps or with expired legacy timestamps); Guest remains isolated", async () => {
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const guestDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const ts = past();

  // Brand-new or legacy-expired Labourer (no active labourAccessUntil)
  await seedAdminDoc("users", LABOUR_UID, {
    ...baseUserPayload(LABOUR_UID, "LABOUR", ts),
    labourAccessUntil: new Date(Date.now() - DAY_MS),
  });
  // Brand-new or legacy-expired Contractor (no active contractorAccessUntil)
  await seedAdminDoc("users", CONTRACTOR_UID, {
    ...baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts),
    contractorAccessUntil: new Date(Date.now() - DAY_MS),
  });
  await seedAdminDoc("users", GUEST_UID, baseUserPayload(GUEST_UID, "GUEST", ts));

  // Seed an open Guest problem post & consented worker payment_details
  await seedAdminDoc("problem_posts", "p_unlocked_test", {
    guestId: GUEST_UID,
    guestName: "Ananya",
    guestPhone: "",
    title: "Broken pipe",
    description: "Need help",
    category: "Plumbing",
    location: "Bengaluru",
    status: "OPEN",
    requestCount: 0,
    createdAt: ts,
    updatedAt: ts,
  });
  await assertSucceeds(
    labourDb.collection("payment_details").doc(`u_${LABOUR_UID}`).set(samplePaymentDetails(LABOUR_UID, `u_${LABOUR_UID}`, true))
  );

  // Both Contractor and Labourer can immediately read problem_posts and submit solve_requests
  await assertSucceeds(contractorDb.collection("problem_posts").doc("p_unlocked_test").get());
  await assertSucceeds(labourDb.collection("problem_posts").doc("p_unlocked_test").get());
  await assertSucceeds(
    labourDb.collection("solve_requests").doc("sr_unlocked").set({
      postId: "p_unlocked_test",
      postTitle: "Broken pipe",
      guestId: GUEST_UID,
      guestName: "Ananya",
      guestPhone: "",
      labourId: LABOUR_UID,
      labourName: "Ramesh",
      labourOccupation: "Plumber",
      labourPhone: "+919876543210",
      message: "Can fix today",
      estimatedPrice: "500",
      estimatedTime: "2 hours",
      status: "PENDING",
      participantUids: [GUEST_UID, LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Contractor immediately reads consented worker payment_details; Guest cannot
  await assertSucceeds(contractorDb.collection("payment_details").doc(`u_${LABOUR_UID}`).get());
  await assertFails(guestDb.collection("payment_details").doc(`u_${LABOUR_UID}`).get());
});

test("Audit rules: server-only reviews/{hireId}, users.entitlements protection, payments write denial, and hire deliveryStatus transitions", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  await seedAdminDoc("users", CONTRACTOR_UID, baseUserPayload(CONTRACTOR_UID, "CONTRACTOR", ts));
  await seedAdminDoc("users", LABOUR_UID, baseUserPayload(LABOUR_UID, "LABOUR", ts));
  await seedAdminDoc("reviews", "hire_done_1", {
    hireId: "hire_done_1",
    labourId: "lp_1",
    contractorId: CONTRACTOR_UID,
    rating: 5,
    text: "Verified work",
    createdAt: ts,
  });
  await seedAdminDoc("payments", "order_wage_1", {
    orderId: "order_wage_1",
    participantUids: [CONTRACTOR_UID, LABOUR_UID],
    status: "PENDING",
    amountInr: 1200,
  });
  await seedAdminDoc("hire_requests", "hire_live_1", {
    contractorId: CONTRACTOR_UID,
    labourOwnerUid: LABOUR_UID,
    status: "PENDING",
    deliveryStatus: "SENT",
    participantUids: [CONTRACTOR_UID, LABOUR_UID],
    createdAt: ts,
    updatedAt: ts,
  });

  // Clients can read verified reviews, but NEVER write/update/delete them directly
  await assertSucceeds(contractorDb.collection("reviews").doc("hire_done_1").get());
  await assertFails(contractorDb.collection("reviews").doc("hire_fake").set({ rating: 5 }));
  await assertFails(contractorDb.collection("reviews").doc("hire_done_1").update({ rating: 1 }));
  await assertFails(contractorDb.collection("reviews").doc("hire_done_1").delete());

  // Clients can NEVER write users/{uid}.entitlements directly
  await assertFails(
    contractorDb.collection("users").doc(CONTRACTOR_UID).update({
      entitlements: { CONTRACTOR: { active: true } },
      updatedAt: past(100),
    })
  );

  // Clients can read participating wage payment doc, NEVER write/forge status
  await assertSucceeds(contractorDb.collection("payments").doc("order_wage_1").get());
  await assertFails(intruderDb.collection("payments").doc("order_wage_1").get());
  await assertFails(contractorDb.collection("payments").doc("order_wage_1").update({ status: "PAID" }));
  await assertFails(contractorDb.collection("payments").doc("order_wage_fake").set({ status: "PAID" }));

  // Recipient labourer CAN mark deliveryStatus = DELIVERED / SEEN on PENDING hire_requests; intruder CANNOT
  await assertSucceeds(
    labourDb.collection("hire_requests").doc("hire_live_1").update({
      deliveryStatus: "DELIVERED",
      deliveredAt: past(500),
      updatedAt: past(400),
    })
  );
  await assertSucceeds(
    labourDb.collection("hire_requests").doc("hire_live_1").update({
      deliveryStatus: "SEEN",
      seenAt: past(300),
      updatedAt: past(200),
    })
  );
  await assertFails(
    intruderDb.collection("hire_requests").doc("hire_live_1").update({
      deliveryStatus: "SEEN",
      updatedAt: past(100),
    })
  );
  // Recipient CANNOT sneak a status change inside a deliveryStatus update
  await assertFails(
    labourDb.collection("hire_requests").doc("hire_live_1").update({
      deliveryStatus: "SEEN",
      status: "COMPLETED",
      updatedAt: past(100),
    })
  );
});

test("18. Retired subscription, redeem, and manual UTR collections enforce strict zero client access", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const ts = past();

  await seedAdminDoc("subscriptions", CONTRACTOR_UID, { uid: CONTRACTOR_UID, status: "ACTIVE", updatedAt: ts });
  await seedAdminDoc("subscription_orders", "ord_1", { userId: CONTRACTOR_UID, status: "PAID" });
  await seedAdminDoc("subscription_invoices", "inv_1", { userId: CONTRACTOR_UID });
  await seedAdminDoc("manual_utr_submissions", "utr_1", { userId: CONTRACTOR_UID });
  await seedAdminDoc("redeemCodes", "hash_1", { active: false });
  await seedAdminDoc("redemptions", CONTRACTOR_UID, { uid: CONTRACTOR_UID });

  // Zero client read or write on all retired subscription/redeem collections
  await assertFails(contractorDb.collection("subscriptions").doc(CONTRACTOR_UID).get());
  await assertFails(contractorDb.collection("subscriptions").doc(CONTRACTOR_UID).set({ status: "ACTIVE" }));
  await assertFails(contractorDb.collection("subscription_orders").doc("ord_1").get());
  await assertFails(contractorDb.collection("subscription_invoices").doc("inv_1").get());
  await assertFails(contractorDb.collection("manual_utr_submissions").doc("utr_1").get());
  await assertFails(contractorDb.collection("redeemCodes").doc("hash_1").get());
  await assertFails(contractorDb.collection("redemptions").doc(CONTRACTOR_UID).get());
  await assertFails(contractorDb.collection("redemptions").doc(CONTRACTOR_UID).set({ uid: CONTRACTOR_UID }));
});

test("19. Real-time hire_requests/{hireId}/messages enforces participant privacy and recipient-only DELIVERED/SEEN receipts", async () => {
  const contractorDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const labourDb = testEnv.authenticatedContext(LABOUR_UID).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER_UID).firestore();
  const ts = past();

  await seedAdminDoc("hire_requests", "hire_chat_1", {
    contractorId: CONTRACTOR_UID,
    labourOwnerUid: LABOUR_UID,
    status: "PENDING",
    participantUids: [CONTRACTOR_UID, LABOUR_UID],
    createdAt: ts,
    updatedAt: ts,
  });

  const contractorMsgRef = contractorDb
    .collection("hire_requests")
    .doc("hire_chat_1")
    .collection("messages")
    .doc("msg_1");
  const labourMsgRef = labourDb
    .collection("hire_requests")
    .doc("hire_chat_1")
    .collection("messages")
    .doc("msg_1");
  const intruderMsgRef = intruderDb
    .collection("hire_requests")
    .doc("hire_chat_1")
    .collection("messages")
    .doc("msg_1");

  // Contractor CAN send a valid message with status = SENT
  await assertSucceeds(
    contractorMsgRef.set({
      hireId: "hire_chat_1",
      clientMessageId: "cmsg_1",
      senderUid: CONTRACTOR_UID,
      senderName: "Vikram",
      senderRole: "CONTRACTOR",
      recipientUid: LABOUR_UID,
      text: "Can you join at 8 AM tomorrow?",
      status: "SENT",
      participantUids: [CONTRACTOR_UID, LABOUR_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Both participants can update hire_requests lastMessageText preview
  await assertSucceeds(
    contractorDb.collection("hire_requests").doc("hire_chat_1").update({
      lastMessageText: "Can you join at 8 AM tomorrow?",
      lastMessageSenderUid: CONTRACTOR_UID,
      lastMessageAt: past(400),
      updatedAt: past(400),
    })
  );

  // Labourer (recipient) can read the message and transition SENT -> DELIVERED -> SEEN
  await assertSucceeds(labourMsgRef.get());
  await assertSucceeds(
    labourMsgRef.update({
      status: "DELIVERED",
      deliveredAt: past(300),
      updatedAt: past(300),
    })
  );
  await assertSucceeds(
    labourMsgRef.update({
      status: "SEEN",
      seenAt: past(200),
      updatedAt: past(200),
    })
  );

  // Sender CANNOT tamper with message text or forge SEEN status
  await assertFails(
    contractorMsgRef.update({
      text: "Tampered text",
      updatedAt: past(100),
    })
  );
  await assertFails(
    contractorMsgRef.update({
      status: "SEEN",
      seenAt: past(100),
      updatedAt: past(100),
    })
  );

  // Intruder CANNOT read, create, update, or delete messages
  await assertFails(intruderMsgRef.get());
  await assertFails(
    intruderDb
      .collection("hire_requests")
      .doc("hire_chat_1")
      .collection("messages")
      .doc("msg_spoof")
      .set({
        hireId: "hire_chat_1",
        clientMessageId: "cmsg_spoof",
        senderUid: CONTRACTOR_UID,
        senderName: "Fake",
        senderRole: "CONTRACTOR",
        recipientUid: LABOUR_UID,
        text: "Spoofed",
        status: "SENT",
        participantUids: [CONTRACTOR_UID, LABOUR_UID],
        createdAt: ts,
        updatedAt: ts,
      })
  );
  await assertFails(labourMsgRef.delete());
  await assertFails(contractorMsgRef.delete());
});










