// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { correctReceipt } = require("./receipt-corrections");
const { recordExpense } = require("./expenses");

function fixture() {
  const originalRows = [{ id: "milk", name: "Milk", quantity: 2, priceCents: "400" }, { id: "bread", name: "Bread", quantity: 1, priceCents: "200" }];
  const expense = { id: "receipt", householdId: "home", paidBy: "alice", totalAmountCents: "600", shares: { alice: "300", bob: "300" } };
  const decodeRows = rows => rows.map(r => ({ ...r, quantity: BigInt(r.quantity), priceCents: BigInt(r.priceCents) }));
  const decodeExpense = value => ({ ...value, totalAmountCents: BigInt(value.totalAmountCents), shares: Object.fromEntries(Object.entries(value.shares).map(([id, amount]) => [id, BigInt(amount)])) });
  const records = new Map([
    ["households/home", { type: "SHARED", memberIds: ["alice", "bob"] }],
    ["users/alice/inventorySubmissions/receipt", { id: "receipt", ownerId: "alice", householdId: "home", rows: decodeRows(originalRows) }],
    ["households/home/expenses/receipt", decodeExpense(expense)],
    ["users/alice/expenseSubmissions/receipt", { householdId: "home" }],
    ...originalRows.map((row, i) => [`items/receipt_${i}`, { id: `receipt_${i}`, ownerId: "alice", householdId: "home", name: row.name, quantity: BigInt(row.quantity), status: "ACTIVE", sharing: "SHARED", category: "groceries" }]),
  ]);
  const ref = path => ({ path, collection: name => ({ doc: id => ref(`${path}/${name}/${id}`) }) });
  const db = { collection: name => ({ doc: id => ref(`${name}/${id}`) }), runTransaction: async callback => {
    const writes = [];
    const result = await callback({ get: async r => ({ data: () => records.get(r.path) }),
      set: (r, data) => writes.push(() => records.set(r.path, data)),
      create: (r, data) => { assert.equal(records.has(r.path), false); writes.push(() => records.set(r.path, data)); },
      update: (r, data) => writes.push(() => records.set(r.path, { ...records.get(r.path), ...data })),
      delete: r => writes.push(() => records.delete(r.path)) });
    writes.forEach(write => write());
    return result;
  }};
  const request = { operationId: "correction", title: "Courses Migros", originalTitle: "", originalRows, originalExpense: expense,
    rows: [{ ...originalRows[0], name: "Oat milk", quantity: 3, priceCents: "450" }, { id: "apples", name: "Apples", quantity: 1, priceCents: "150" }],
    expense: { ...expense, paidBy: "bob" } };
  return { db, records, request };
}

function privateFixture() {
  const value = fixture();
  value.records.set('households/home', { type: 'PRIVATE', createdBy: 'alice', memberIds: ['alice'] });
  value.records.delete('households/home/expenses/receipt');
  value.records.delete('users/alice/expenseSubmissions/receipt');
  for (const [key, item] of value.records) if (key.startsWith('items/')) item.sharing = 'PERSONAL';
  value.records.set('users/alice/receiptBackups/receipt', { ownerId: 'alice', householdId: 'home', draft: false, photoReady: true });
  value.request = { ...value.request, expense: null, originalExpense: null,
    receipt: { id: 'receipt', householdId: 'home' } };
  return value;
}

test('private corrections update rows, title and revision once without creating shared finances', async () => {
  const { db, records, request } = privateFixture();
  await correctReceipt(db, 'alice', request);
  assert.equal(records.get('items/receipt_0').name, 'Oat milk');
  assert.equal(records.get('items/receipt_0').quantity, 3n);
  assert.equal(records.has('items/receipt_1'), false);
  assert.equal(records.get('items/receipt_edit_correction_1').sharing, 'PERSONAL');
  const backup = records.get('users/alice/receiptBackups/receipt');
  assert.equal(backup.title, request.title);
  assert.equal(backup.revision, 1);
  assert.equal(backup.photoReady, true);
  assert.equal(JSON.parse(backup.submission).sharing, 'PERSONAL');
  assert.equal(JSON.parse(backup.submission).expense, undefined);
  assert.equal([...records.keys()].some(k => /expenses|expenseSubmissions|financeMetadata/.test(k)), false);
  const after = structuredClone(records);
  await correctReceipt(db, 'alice', request);
  assert.deepEqual(records, after);
  await assert.rejects(correctReceipt(db, 'alice', { ...request, operationId: 'stale' }), { code: 'failed-precondition' });
  assert.deepEqual(records, after);
});

test('private correction cannot bypass household ownership or the shared correction protocol', async () => {
  for (const change of [
    f => f.records.get('households/home').createdBy = 'bob',
    f => f.records.get('households/home').type = 'SHARED',
    f => f.records.get('households/home').memberIds = [],
    f => f.request.ownerId = 'bob',
    f => f.request.receipt = { id: 'receipt' },
    f => f.request.originalExpense = { id: 'forged' },
    f => f.request.rows[0].priceCents = null,
  ]) {
    const f = privateFixture();
    change(f);
    const before = structuredClone(f.records);
    await assert.rejects(correctReceipt(f.db, 'alice', f.request));
    assert.deepEqual(f.records, before);
  }
});

test("updates inventory and ledger once and preserves unrelated item metadata", async () => {
  const { db, records, request } = fixture();
  assert.deepEqual(await correctReceipt(db, "alice", request), { operationId: "correction" });
  assert.equal(records.get("items/receipt_0").name, "Oat milk");
  assert.equal(records.get("items/receipt_0").quantity, 3n);
  assert.equal(records.get("items/receipt_0").category, "groceries");
  assert.equal(records.has("items/receipt_1"), false);
  assert.equal(records.get("items/receipt_edit_correction_1").name, "Apples");
  assert.equal(records.get("households/home/expenses/receipt").paidBy, "bob");
  const size = records.size;
  await correctReceipt(db, "alice", request);
  assert.equal(records.size, size);
  await assert.rejects(correctReceipt(db, "alice", { ...request, title: "different" }), { code: "already-exists" });
});

test("current household member edits another author's saved receipt without changing ownership", async () => {
  const { db, records, request } = fixture();
  records.set('users/alice/receiptBackups/receipt', { ownerId: 'alice', householdId: 'home', draft: false, photoReady: true });
  await correctReceipt(db, "bob", { ...request, ownerId: "alice" });
  assert.equal(records.get("users/alice/inventorySubmissions/receipt").ownerId, "alice");
  assert.equal(records.get("items/receipt_edit_correction_1").ownerId, "alice");
  assert.equal(records.has("users/bob/inventorySubmissions/receipt"), false);
  const backup = records.get('users/alice/receiptBackups/receipt');
  assert.equal(backup.title, request.title);
  assert.equal(backup.photoReady, true);
  const snapshot = JSON.parse(backup.submission);
  assert.equal(snapshot.ownerId, 'alice');
  assert.equal(snapshot.expenseProgress, 'CONFIRMED');
  assert.equal(snapshot.rows[0].name, 'Oat milk');
  records.get('households/home').memberIds = ['alice'];
  await assert.rejects(correctReceipt(db, 'bob', { ...request, ownerId: 'alice' }), { code: 'permission-denied' });
  const before = structuredClone(records);
  await assert.rejects(correctReceipt(db, "outsider", { ...request, ownerId: "alice" }));
  assert.deepEqual(records, before);
});

test("rejects outsiders, forged original rows and participants without partial writes", async () => {
  for (const alter of [
    r => ({ ...r, originalRows: r.originalRows.map(row => ({ ...row, name: "forged" })) }),
    r => ({ ...r, expense: { ...r.expense, paidBy: "outsider" } }),
    r => ({ ...r, expense: { ...r.expense, shares: { outsider: "600" } } }),
    r => ({ ...r, expense: { ...r.expense, totalAmountCents: "601" } }),
  ]) {
    const { db, records, request } = fixture();
    const before = structuredClone(records);
    await assert.rejects(correctReceipt(db, "alice", alter(request)));
    assert.deepEqual(records, before);
  }
  const { db, request } = fixture();
  await assert.rejects(correctReceipt(db, null, request), { code: "unauthenticated" });
  await assert.rejects(correctReceipt(db, "outsider", request), { code: "permission-denied" });
  await assert.rejects(correctReceipt(db, "bob", request), { code: "failed-precondition" });
});

test("preserves the row cost-sharing choice in the inventory marker and receipt backup", async () => {
  const { db, records, request } = fixture();
  const marker = "users/alice/inventorySubmissions/receipt";
  const backup = "users/alice/receiptBackups/receipt";
  records.set(backup, { ownerId: "alice", householdId: "home", draft: false });
  const edit = {
    ...request,
    originalRows: request.originalRows.map(row => ({ ...row, includedInExpense: true })),
    rows: request.rows.map((row, i) => ({ ...row, includedInExpense: i !== 0 })),
    expense: { ...request.expense, totalAmountCents: "150", shares: { alice: "75", bob: "75" } },
  };
  await correctReceipt(db, "alice", edit);
  await correctReceipt(db, "alice", edit);
  assert.equal(records.get(marker).rows[0].includedInExpense, false);
  assert.equal(Object.hasOwn(records.get(marker).rows[1], "includedInExpense"), false);
  assert.equal(JSON.parse(records.get(backup).submission).rows[0].includedInExpense, false);
  assert.equal(records.get("items/receipt_0").sharing, "SHARED");

  const followUp = {
    ...edit, operationId: "next", originalRevision: 1, originalTitle: edit.title,
    originalRows: edit.rows, originalExpense: edit.expense,
  };
  const before = structuredClone(records);
  await assert.rejects(correctReceipt(db, "alice", {
    ...followUp,
    originalRows: edit.rows.map(({ includedInExpense, ...row }) => row),
  }), { code: "failed-precondition" });
  await assert.rejects(correctReceipt(db, "alice", {
    ...followUp,
    rows: edit.rows.map(row => ({ ...row, includedInExpense: "false" })),
  }), { code: "invalid-argument" });
  assert.deepEqual(records, before);
  await correctReceipt(db, "alice", followUp);
  assert.equal(records.get(marker).rows[0].includedInExpense, false);
});

test("only the receipt owner can remove or restore a charge; stale expense replays stay blocked", async () => {
  const { db, records, request } = fixture();
  const backup = "users/alice/receiptBackups/receipt";
  const ledger = "households/home/expenses/receipt";
  records.set(backup, { ownerId: "alice", householdId: "home", draft: false });
  const excluded = request.originalRows.map(row => ({ ...row, priceCents: null, includedInExpense: false }));
  const edit = {
    ...request, ownerId: "alice", rows: excluded, expense: null,
    receipt: { id: "receipt", householdId: "home" },
  };
  const before = structuredClone(records);
  await assert.rejects(correctReceipt(db, "outsider", edit), { code: "permission-denied" });
  await assert.rejects(correctReceipt(db, "bob", { ...edit, rows: request.originalRows }),
    { code: "invalid-argument" });
  await assert.rejects(correctReceipt(db, "bob", edit), { code: "permission-denied" });
  assert.deepEqual(records, before);
  await correctReceipt(db, "alice", edit);
  await correctReceipt(db, "alice", edit);
  assert.equal(records.has(ledger), false);
  assert.equal(records.get("items/receipt_0").name, "Milk");
  assert.equal(records.get("items/receipt_1").name, "Bread");
  const saved = JSON.parse(records.get(backup).submission);
  assert.equal(saved.inventoryConfirmed, true);
  assert.equal(Object.hasOwn(saved, "expense"), false);
  assert.equal(records.get(backup).revision, 1);
  await assert.rejects(recordExpense(db, "alice", request.originalExpense), { code: "already-exists" });
  await assert.rejects(recordExpense(db, "bob", request.originalExpense), { code: "already-exists" });
  assert.equal(records.has(ledger), false);

  const restore = {
    ...request, ownerId: "alice", operationId: "restore", originalTitle: edit.title,
    originalRevision: 1, originalRows: excluded, originalExpense: null,
  };
  const afterRemoval = structuredClone(records);
  await assert.rejects(correctReceipt(db, "bob", {
    ...restore, expense: { ...restore.expense, paidBy: "bob" },
  }), { code: "permission-denied" });
  assert.deepEqual(records, afterRemoval);

  const inventoryEdit = { ...edit, operationId: "peer-inventory-edit",
    originalTitle: edit.title, originalRevision: 1, originalRows: excluded, originalExpense: null };
  await correctReceipt(db, "bob", inventoryEdit);
  assert.equal(records.has(ledger), false);
  await correctReceipt(db, "alice", { ...restore, originalRevision: 2 });
  assert.equal(records.get(ledger).totalAmountCents, 600n);
  assert.equal(records.get(backup).revision, 3);
});

test("keeps consumed quantities and resolves an inventory-confirmed purchase with no expense yet", async () => {
  const { db, records, request } = fixture();
  records.get("items/receipt_0").quantity = 1n;
  records.delete("households/home/expenses/receipt");
  records.delete("users/alice/expenseSubmissions/receipt");
  await correctReceipt(db, "alice", request);
  assert.equal(records.get("items/receipt_0").quantity, 2n);
  assert.equal(records.get("households/home/expenses/receipt").totalAmountCents, 600n);
});

test("detects stale edits and never recreates a consumed or removed item", async () => {
  const { db, records, request } = fixture();
  records.delete("items/receipt_0");
  const before = structuredClone(records);
  await assert.rejects(correctReceipt(db, "alice", request), { code: "failed-precondition" });
  assert.deepEqual(records, before);
  const priceOnly = { ...request, rows: request.originalRows, expense: request.originalExpense };
  await correctReceipt(db, "alice", priceOnly);
  assert.equal(records.has("items/receipt_0"), false);
});


test("peers cannot rename, change quantity or remove a personal item; owners can", async () => {
  for (const mode of ["rename", "quantity", "remove"]) {
    const { db, records, request } = fixture();
    records.get("items/receipt_0").sharing = "PERSONAL";
    const revised = request.originalRows.map(row => ({ ...row }));
    if (mode === "rename") revised[0].name = "Private milk";
    if (mode === "quantity") revised[0].quantity++;
    if (mode === "remove") { revised.shift(); revised[0].priceCents = "600"; }
    const edit = { ...request, ownerId: "alice", rows: revised, expense: request.originalExpense };
    const before = structuredClone(records);
    await assert.rejects(correctReceipt(db, "bob", edit), { code: "permission-denied" });
    assert.deepEqual(records, before);
    await correctReceipt(db, "alice", edit);
    assert.equal(records.has("users/alice/receiptCorrections/correction"), true);
  }
});

test("title-only corrections invalidate stale peer edits but identical retries still succeed", async () => {
  const { db, records, request } = fixture();
  const first = { ...request, rows: request.originalRows, expense: request.originalExpense, title: "New title" };
  await correctReceipt(db, "alice", first);
  await correctReceipt(db, "alice", first);
  const before = structuredClone(records);
  const stale = { ...request, ownerId: "alice", operationId: "peer-edit" };
  await assert.rejects(correctReceipt(db, "bob", stale), { code: "failed-precondition" });
  assert.deepEqual(records, before);
  await correctReceipt(db, "bob", { ...stale, originalTitle: "New title", originalRevision: 1 });
  assert.equal(records.get("users/alice/receiptItemLinks/receipt").title, request.title);
});


test("receipt revisions advance once and reject stale revisions even when content matches", async () => {
  const { db, records, request } = fixture();
  records.set('users/alice/receiptBackups/receipt', { ownerId: 'alice', householdId: 'home', draft: false });
  const unchanged = { ...request, title: '', rows: request.originalRows, expense: request.originalExpense, originalRevision: 0 };
  await correctReceipt(db, 'alice', unchanged);
  assert.equal(records.get('users/alice/receiptItemLinks/receipt').revision, 1);
  assert.equal(records.get('users/alice/receiptBackups/receipt').revision, 1);
  await correctReceipt(db, 'alice', unchanged);
  assert.equal(records.get('users/alice/receiptBackups/receipt').revision, 1);
  await assert.rejects(correctReceipt(db, 'alice', { ...unchanged, operationId: 'stale' }), { code: 'failed-precondition' });
  await correctReceipt(db, 'alice', { ...unchanged, operationId: 'next', originalRevision: 1 });
  assert.equal(records.get('users/alice/receiptBackups/receipt').revision, 2);
  for (const originalRevision of [-1, 0.5, Number.MAX_SAFE_INTEGER, '1']) {
    await assert.rejects(correctReceipt(db, 'alice', { ...unchanged, operationId: 'invalid', originalRevision }), { code: 'invalid-argument' });
  }
});

test('correction of a direct receipt preserves ledger shape, time, payer and author', async () => {
  const { db, records, request } = fixture();
  const path = 'households/home/expenses/receipt';
  const { shares, ...original } = { ...records.get(path), authorId: 'alice' };
  const createdAt = new Date('2026-12-01T00:00:00Z');
  records.set(path, { ...original, participants: Object.keys(shares), createdAt });
  const baseline = structuredClone(records);
  await assert.rejects(correctReceipt(db, 'alice', request), { code: 'permission-denied' });
  assert.deepEqual(records, baseline);

  const allocation = { ...request.originalExpense, shares: { bob: '600' } };
  await assert.rejects(
    correctReceipt(db, 'bob', { ...request, ownerId: 'alice', expense: allocation }),
    { code: 'permission-denied' },
  );
  assert.deepEqual(records, baseline);
  await correctReceipt(db, 'alice', { ...request, expense: allocation });
  assert.deepEqual(records.get(path), { ...original, participants: ['bob'], createdAt });
});

test('receipt metadata stays editable after an independent ledger edit', async () => {
  const { db, records, request } = fixture();
  const path = 'households/home/expenses/receipt';
  const { shares, ...original } = records.get(path);
  const adjusted = { ...original, participants: Object.keys(shares), totalAmountCents: 890n, createdAt: new Date() };
  records.set(path, adjusted);
  const backup = 'users/alice/receiptBackups/receipt';
  records.set(backup, {
    ownerId: 'alice', householdId: 'home', draft: false,
    submission: JSON.stringify({ expense: request.originalExpense }),
  });

  await correctReceipt(db, 'bob', { ...request, ownerId: 'alice', expense: request.originalExpense });
  assert.deepEqual(records.get(path), adjusted);
  assert.equal(records.get(backup).title, request.title);
});

const day = text => new Date(`${text}T00:00:00Z`).getTime();

test('a correction carries the category and expiration date to the fridge and the reopened receipt', async () => {
  const { db, records, request } = privateFixture();
  request.originalRows = request.originalRows.map(r => ({ ...r }));
  request.rows = [
    { ...request.originalRows[0], category: 'DAIRY', expirationDate: '2027-03-14' },
    { ...request.originalRows[1] },
    { id: 'apples', name: 'Apples', quantity: 1, priceCents: '150', category: 'FRUITS', expirationDate: '2027-04-01' },
  ];
  await correctReceipt(db, 'alice', request);

  const milk = records.get('items/receipt_0');
  assert.equal(milk.category, 'DAIRY');
  assert.equal(milk.expirationDate.toMillis(), day('2027-03-14'));
  assert.equal(milk.name, 'Milk');
  assert.equal(milk.quantity, 2n);
  assert.equal(records.get('items/receipt_1').category, 'groceries');
  const apples = records.get('items/receipt_edit_correction_2');
  assert.equal(apples.category, 'FRUITS');
  assert.equal(apples.expirationDate.toMillis(), day('2027-04-01'));

  const saved = JSON.parse(records.get('users/alice/receiptBackups/receipt').submission).rows;
  assert.equal(saved[0].category, 'DAIRY');
  assert.equal(saved[0].expirationDate, '2027-03-14');
  assert.equal(Object.hasOwn(saved[1], 'category'), false);
  const marker = records.get('users/alice/inventorySubmissions/receipt').rows;
  assert.ok(marker.every(r => !Object.hasOwn(r, 'category') && !Object.hasOwn(r, 'expirationDate')));
});

test('a rename keeps the receipt category and expiration date and leaves them alone in the fridge', async () => {
  const { db, records, request } = privateFixture();
  const detailed = { ...request.originalRows[0], category: 'DAIRY', expirationDate: '2027-03-14' };
  request.originalRows = [detailed, request.originalRows[1]];
  request.rows = [{ ...detailed, name: 'Oat milk' }, request.originalRows[1]];
  records.get('items/receipt_0').category = 'FROZEN';
  await correctReceipt(db, 'alice', request);

  const milk = records.get('items/receipt_0');
  assert.equal(milk.name, 'Oat milk');
  assert.equal(milk.category, 'FROZEN');
  assert.equal(Object.hasOwn(milk, 'expirationDate'), false);
  const saved = JSON.parse(records.get('users/alice/receiptBackups/receipt').submission).rows[0];
  assert.equal(saved.category, 'DAIRY');
  assert.equal(saved.expirationDate, '2027-03-14');

  const next = { ...request, operationId: 'second', originalRevision: 1, originalTitle: request.title,
    originalRows: request.rows, rows: [{ ...request.rows[0], name: 'Milk' }, request.rows[1]] };
  await correctReceipt(db, 'alice', next);
  assert.equal(records.get('items/receipt_0').name, 'Milk');
});

test('a correction rejects unknown categories and invalid expiration dates', async () => {
  for (const details of [
    { category: 'groceries' }, { category: null }, { expirationDate: '2027-02-30' },
    { expirationDate: '14/03/2027' }, { expirationDate: 1789000000000 }, { expirationDate: null },
  ]) {
    const { db, records, request } = privateFixture();
    request.rows = [{ ...request.originalRows[0], ...details }, request.originalRows[1]];
    const before = structuredClone(records);
    await assert.rejects(correctReceipt(db, 'alice', request), { code: 'invalid-argument' });
    assert.deepEqual(records, before);
  }
});
