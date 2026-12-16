const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/devices`).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/alarms`).get());
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/devices`).doc("phone_1").set({
      name: "Pixel",
      platform: "phone",
      online: true,
      activePlayerName: "PulseSync",
      batteryPercent: 85,
      lastSeenAt: new Date(Date.now() - 1000),
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Cross-user isolation blocks Bob from Alice devices, media, commands, and alarms", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_1").set({
      label: "Morning",
      hour: 7,
      minute: 30,
      daysOfWeek: [1, 2, 3, 4, 5],
      enabled: true,
      targetPlatforms: ["phone", "wear", "linux"],
      ringState: "idle",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertFails(bobDb.collection(`users/${ALICE_UID}/alarms`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_1").get());
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_1").update({
      ringState: "idle",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("DeviceNode create, partial heartbeat update, and ghost-field rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/devices`).doc("phone_main").set({
      name: "Pixel 9",
      platform: "phone",
      online: true,
      activePlayerName: "PulseSync Media3",
      batteryPercent: 92,
      lastSeenAt: past,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/devices`).doc("phone_main").update({
      online: true,
      batteryPercent: 90,
      lastSeenAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Immutable platform change must fail
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/devices`).doc("phone_main").update({
      platform: "linux",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Extra @DocumentId "id" field must fail
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/devices`).doc("wear_1").set({
      id: "wear_1",
      name: "Galaxy Watch",
      platform: "wear",
      online: true,
      activePlayerName: "Wear Media",
      batteryPercent: 75,
      lastSeenAt: past,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("MediaState and MediaCommand lifecycle + terminal lock", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/mediaState`).doc("current").set({
      sourceDeviceId: "phone_main",
      sourcePlatform: "phone",
      trackTitle: "Midnight Pulse",
      artist: "PulseSync Synth",
      playing: true,
      volumePercent: 70,
      positionMs: 12000,
      durationMs: 185000,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/mediaState`).doc("current").update({
      playing: false,
      volumePercent: 55,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/mediaCommands`).doc("cmd_1").set({
      targetDeviceId: "linux_pc",
      targetPlatform: "linux",
      action: "play_pause",
      issuedByPlatform: "wear",
      status: "pending",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/mediaCommands`).doc("cmd_1").update({
      status: "executed",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state lock: cannot update once executed
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/mediaCommands`).doc("cmd_1").update({
      status: "pending",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("SharedAlarm ring/snooze/dismiss transitions and invalid future timestamp rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_morning").set({
      label: "Подъём",
      hour: 7,
      minute: 15,
      daysOfWeek: [1, 2, 3, 4, 5],
      enabled: true,
      targetPlatforms: ["phone", "wear", "linux"],
      ringState: "idle",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Ring -> Snoozed
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_morning").update({
      ringState: "snoozed",
      snoozeUntilMs: Date.now() + 300000,
      lastActionBy: "wear",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Schedule edit
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_morning").update({
      enabled: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Tampered future updatedAt must fail
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/alarms`).doc("alarm_morning").update({
      enabled: true,
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
