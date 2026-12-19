const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_user_123";
const BOB_UID = "bob_user_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any user profile or conversation", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      language: "hi",
      voiceName: "Aoede",
      themeMode: "system",
      kidsStars: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get());
});

test("Owner can create and partially update profile; invalid fields and ghost keys fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const later = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Asha",
      language: "hi",
      voiceName: "Aoede",
      themeMode: "light",
      kidsStars: 5,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "hinglish",
      kidsStars: 10,
      updatedAt: later,
    })
  );

  // Reject immutable createdAt update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: later,
      updatedAt: later,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject shadow/ghost field on create
  await assertFails(
    aliceDb.collection("users").doc("alice_other").set({
      userId: "alice_other",
      displayName: "Ghost",
      language: "hi",
      voiceName: "Aoede",
      themeMode: "dark",
      kidsStars: 0,
      isAdmin: true,
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Owner can manage conversations and messages; cross-user access denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const later = new Date(Date.now() - 1000);

  const convRef = aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1");
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "सारा से बातचीत",
      mode: "smart",
      preview: "नमस्ते सारा",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update on conversation
  await assertSucceeds(
    convRef.update({
      preview: "आज का मौसम कैसा है?",
      messageCount: 2,
      updatedAt: later,
    })
  );

  // List own conversations (empty or non-empty)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").orderBy("updatedAt", "desc").get()
  );

  // Create message without optional sources
  const msg1Ref = convRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msg1Ref.set({
      userId: ALICE_UID,
      role: "user",
      text: "भारत की राजधानी क्या है?",
      mode: "smart",
      hasAttachment: false,
      createdAt: created,
    })
  );

  // Create message with optional sources
  const msg2Ref = convRef.collection("messages").doc("msg_2");
  await assertSucceeds(
    msg2Ref.set({
      userId: ALICE_UID,
      role: "model",
      text: "भारत की राजधानी नई दिल्ली है।",
      mode: "smart",
      sources: ["https://india.gov.in"],
      hasAttachment: false,
      createdAt: later,
    })
  );

  // Reject message update (messages are append-only)
  await assertFails(msg1Ref.update({ text: "tampered" }));

  // Reject @DocumentId `id` field inside payload
  await assertFails(
    convRef.collection("messages").doc("msg_bad").set({
      id: "msg_bad",
      userId: ALICE_UID,
      role: "user",
      text: "bad",
      mode: "smart",
      hasAttachment: false,
      createdAt: later,
    })
  );

  // Reject Bob reading or writing Alice's conversation or messages
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("conversations").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1").delete()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1").collection("messages").get()
  );
});

test("Reject invalid enum values and oversized message text", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_bad_mode").set({
      userId: ALICE_UID,
      title: "Bad Mode",
      mode: "hacker",
      preview: "",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1").collection("messages").doc("msg_huge").set({
      userId: ALICE_UID,
      role: "user",
      text: "a".repeat(20001),
      mode: "kids",
      hasAttachment: false,
      createdAt: now,
    })
  );
});
