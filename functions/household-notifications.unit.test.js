// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  chatNotification, deliverEatenBatch, handleChatMessage, handleItemAdded, handleReceiptAdded,
  queueEaten, sendToHousehold,
} = require("./household-notifications");

const firstItem = "lumpwXK9vWxJYM6iMl7P";
const batchId = "031dec86-ae21-43c2-82f7-7698662dc20e";
const batchItem = index => `${batchId}_${index}`;
const sharedItem = {
  name: "milk",
  householdId: "home",
  ownerId: "alice",
  sharing: "SHARED",
};
const android = token => ({ token, platform: "ANDROID" });
const eightDaysMs = 8 * 24 * 60 * 60 * 1000;

function fixture(records = {}) {
  const rows = new Map(Object.entries({
    "households/home": { type: "SHARED", memberIds: ["alice", "bob", "chloe"] },
    "profiles/alice": { displayName: "Alice" },
    "users/alice/pushTokens/phone": android("alice-phone"),
    "users/bob/pushTokens/phone": android("bob-phone"),
    ...records,
  }));
  const sent = [];
  const attempts = [];

  function snapshot(path) {
    const value = rows.get(path);
    return { ref: document(path), exists: rows.has(path), data: () => value, get: key => value?.[key] };
  }

  function document(key) {
    return {
      key,
      collection: child => collection(key + "/" + child),
      get: async () => snapshot(key),
      set: async value => rows.set(key, value),
    };
  }

  function collection(path) {
    const docs = () => [...rows.keys()].filter(key =>
      key.startsWith(path + "/") && !key.slice(path.length + 1).includes("/")).map(snapshot);
    return {
      doc: id => document(path + "/" + id),
      get: async () => ({ docs: docs() }),
      where: (field, operator, value) => {
        assert.equal(operator, "==");
        return { get: async () => ({ docs: docs().filter(doc => doc.get(field) === value) }) };
      },
    };
  }

  const db = {
    collection,
    getAll: async (...refs) => refs.map(ref => snapshot(ref.key)),
    runTransaction: fn => fn({
      get: ref => ref.get(),
      create(ref, value) {
        assert.equal(rows.has(ref.key), false);
        return ref.set(value);
      },
      set: (ref, value) => ref.set(value),
      delete: ref => rows.delete(ref.key),
    }),
  };
  const messaging = { async send(push) { attempts.push(push.token); sent.push(push); } };
  return { db, messaging, rows, sent, attempts };
}

test("supports ordinary and older text messages, skipping fridge activity types", () => {
  const message = { senderId: "alice", senderName: "Alice", text: "🥕".repeat(350) };
  assert.deepEqual(chatNotification(message), {
    type: "CHAT_MESSAGE", messageType: "TEXT", senderName: "Alice", text: "🥕".repeat(300),
  });
  assert.deepEqual(chatNotification({ ...message, type: "TEXT" }), chatNotification(message));
  for (const type of ["EATEN", "DISCARDED", "THROWN", "UNKNOWN"]) {
    assert.equal(chatNotification({ ...message, type }), null);
  }
  assert.equal(chatNotification({ text: "missing sender" }), null);
});

test("an incident reuses the chat notification, marked for incident wording", () => {
  const incident = {
    senderId: "alice", senderName: "Alice", type: "INCIDENT", text: "The sink is leaking",
    incidentPhotoPath: "households/home/incidents/alice/photo.jpg",
  };
  assert.deepEqual(chatNotification(incident), {
    type: "CHAT_MESSAGE", messageType: "INCIDENT", senderName: "Alice", text: "The sink is leaking",
  });
  assert.equal(chatNotification({ ...incident, senderId: "" }), null);
});

test("an incident notifies every member's devices except the reporter's", async () => {
  const f = fixture({
    "users/bob/pushTokens/tablet": android("bob-tablet"),
    "users/chloe/pushTokens/phone": android("chloe-phone"),
  });
  const incident = { senderId: "alice", senderName: "Alice", type: "INCIDENT", text: "Broken lamp" };
  await handleChatMessage(f.db, f.messaging, "home", "incident-1", incident);
  await handleChatMessage(f.db, f.messaging, "home", "incident-1", incident);

  const payload = recipientId => ({
    type: "CHAT_MESSAGE", messageType: "INCIDENT", senderName: "Alice", text: "Broken lamp",
    householdId: "home", eventId: "incident-1", recipientId,
  });
  const byToken = (a, b) => a.token.localeCompare(b.token);
  assert.deepEqual(f.sent.map(({ token, data }) => ({ token, data })).sort(byToken), [
    { token: "bob-phone", data: payload("bob") },
    { token: "bob-tablet", data: payload("bob") },
    { token: "chloe-phone", data: payload("chloe") },
  ]);
});

test("chat handling skips fridge activity and households that are not shared", async () => {
  const f = fixture({ "households/solo": { type: "PRIVATE", memberIds: ["alice", "bob"] } });
  const incident = { senderId: "alice", senderName: "Alice", type: "INCIDENT", text: "Broken lamp" };
  await handleChatMessage(f.db, f.messaging, "home", "thrown", { ...incident, type: "THROWN" });
  await handleChatMessage(f.db, f.messaging, "solo", "incident", incident);

  assert.deepEqual(f.sent, []);
});

test("only sends individual alerts for shared items outside a receipt batch", async () => {
  const f = fixture();
  await handleItemAdded(f.db, f.messaging, firstItem, { ...sharedItem, sharing: "PERSONAL" });
  await handleItemAdded(f.db, f.messaging, batchItem(0), sharedItem);
  await handleItemAdded(f.db, f.messaging, `${batchId}_edit_correction_0`, sharedItem);
  await handleItemAdded(f.db, f.messaging, firstItem, sharedItem);

  assert.deepEqual(f.sent.map(push => push.data), [{
    type: "ITEM_ADDED",
    householdId: "home",
    eventId: firstItem,
    recipientId: "bob",
    senderName: "Alice",
    itemName: "milk",
  }]);
});

test("a confirmed receipt sends one count of matching shared inventory rows", async () => {
  const f = fixture({
    [`items/${batchItem(0)}`]: sharedItem,
    [`items/${batchItem(1)}`]: sharedItem,
    [`items/${batchItem(2)}`]: { ...sharedItem, sharing: "PERSONAL" },
    [`items/${batchItem(3)}`]: { ...sharedItem, householdId: "another" },
    [`items/${batchItem(4)}`]: { ...sharedItem, ownerId: "bob" },
  });
  const receipt = { householdId: "home", ownerId: "alice", rows: Array(6).fill({}) };
  await handleReceiptAdded(f.db, f.messaging, "alice", batchId, receipt);
  await handleReceiptAdded(f.db, f.messaging, "alice", batchId, receipt);
  await handleReceiptAdded(f.db, f.messaging, "bob", batchId, receipt);

  assert.deepEqual(f.sent.map(push => push.data), [{
    type: "RECEIPT_ADDED",
    householdId: "home",
    eventId: batchId,
    recipientId: "bob",
    senderName: "Alice",
    count: "2",
  }]);
});

test("eaten events use a fixed five-minute window, including after a retry", async () => {
  const f = fixture();
  const tasks = new Map();
  const queue = {
    async enqueue(data, { id, scheduleTime }) {
      if (tasks.has(id)) throw Object.assign(Error("exists"), { code: "functions/task-already-exists" });
      tasks.set(id, { ...data, due: scheduleTime.getTime() });
    },
  };
  const start = 1234000;
  await queueEaten(f.db, queue, "home", "one", "alice", start);
  const state = "households/home/notificationState/eaten";
  f.rows.get(state).dueAt = BigInt(f.rows.get(state).dueAt);
  await queueEaten(f.db, queue, "home", "two", "alice", start + 299998);
  await queueEaten(f.db, queue, "home", "three", "bob", start + 299999);
  await queueEaten(f.db, queue, "home", "four", "alice", start + 300000);
  await queueEaten(f.db, queue, "home", "one", "alice", start + 300001);

  const [first, next] = [...tasks.values()];
  assert.equal(tasks.size, 2);
  assert.equal(first.due, start + 300000);
  assert.equal(next.due, start + 600000);
  assert.deepEqual(f.rows.get(state + "/events/one").notificationExpireAt,
    new Date(first.due + eightDaysMs));
  assert.deepEqual(f.rows.get(state + "/events/two").notificationExpireAt,
    new Date(first.due + eightDaysMs));
  assert.deepEqual(f.rows.get(state + "/events/four").notificationExpireAt,
    new Date(next.due + eightDaysMs));

  await deliverEatenBatch(f.db, f.messaging, "home", first.batchId);
  await deliverEatenBatch(f.db, f.messaging, "home", first.batchId);
  assert.deepEqual(
    f.sent.map(push => [push.data.recipientId, push.data.type, push.data.count]).sort(),
    [["alice", "FOOD_EATEN", "1"], ["bob", "FOOD_EATEN", "2"]]);
});

test("an arrival racing dispatch starts a new batch once delivery has sealed the first one", async () => {
  const f = fixture();
  const tasks = [];
  const queue = { async enqueue(data) { tasks.push(data); } };
  const start = 1234000;
  await queueEaten(f.db, queue, "home", "one", "alice", start);
  await deliverEatenBatch(f.db, f.messaging, "home", tasks[0].batchId);
  await queueEaten(f.db, queue, "home", "two", "alice", start + 299999);
  assert.notEqual(tasks[0].batchId, tasks[1].batchId);
  await deliverEatenBatch(f.db, f.messaging, "home", tasks[1].batchId);
  assert.deepEqual(f.sent.map(push => push.data.count), ["1", "1"]);
});

test("an interrupted enqueue can retry the original batch", async () => {
  const f = fixture();
  const start = 1234000;
  const missing = { async enqueue() { throw Error("queue down"); } };
  await assert.rejects(queueEaten(f.db, missing, "home", "one", "alice", start), /queue down/);
  const queue = {
    async enqueue(data, { id, scheduleTime }) {
      assert.equal(data.batchId, id);
      assert.equal(scheduleTime.getTime(), start + 300000);
    },
  };
  await queueEaten(f.db, queue, "home", "one", "alice", start + 1000);
});

test("a failed push only retries the devices that failed transiently", async () => {
  const f = fixture({
    "users/bob/pushTokens/other": android("bob-other"),
    "users/chloe/pushTokens/dead": android("invalid-token"),
  });
  let failBobOther = true;
  f.messaging.send = async push => {
    f.attempts.push(push.token);
    if (push.token === "invalid-token") {
      throw Object.assign(Error("invalid token"), {
        code: "messaging/registration-token-not-registered",
      });
    }
    if (push.token === "bob-other" && failBobOther) {
      failBobOther = false;
      throw Error("temporarily unavailable");
    }
    f.sent.push(push);
  };
  const content = uid => uid === "alice" ? null : { type: "CHAT_MESSAGE" };
  await assert.rejects(sendToHousehold(f.db, f.messaging, "home", "one", content),
    /Household delivery failed/);
  await sendToHousehold(f.db, f.messaging, "home", "one", content);

  assert.deepEqual(f.attempts.sort(), ["bob-other", "bob-other", "bob-phone", "invalid-token"].sort());
  assert.equal(f.rows.has("users/chloe/pushTokens/dead"), false);
  assert.equal(f.sent.length, 2);
  assert.equal(f.sent.some(push => push.token === "alice-phone"), false);
  const deliveries = [...f.rows.entries()]
    .filter(([key]) => key.startsWith("householdNotificationDeliveries/"))
    .map(([, delivery]) => delivery);
  assert.equal(deliveries.length, 2);
  for (const { deliveredAt, notificationExpireAt } of deliveries) {
    assert.deepEqual(notificationExpireAt, new Date(deliveredAt.getTime() + eightDaysMs));
  }
});

test("an invalid response for an old token does not delete its replacement", async () => {
  const path = "users/chloe/pushTokens/phone";
  const f = fixture({ [path]: android("old-token") });
  f.messaging.send = async push => {
    if (push.token === "old-token") {
      f.rows.set(path, android("new-token"));
      throw Object.assign(Error("invalid token"), {
        code: "messaging/invalid-registration-token",
      });
    }
    f.sent.push(push);
  };
  const content = uid => uid === "chloe" ? { type: "CHAT_MESSAGE" } : null;

  await sendToHousehold(f.db, f.messaging, "home", "one", content);
  await sendToHousehold(f.db, f.messaging, "home", "two", content);

  assert.deepEqual(f.rows.get(path), android("new-token"));
  assert.deepEqual(f.sent.map(push => push.token), ["new-token"]);
});
