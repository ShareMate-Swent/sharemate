<!-- Co-authored-by: Claude <noreply@anthropic.com> -->
# Offline and online policy

This document is the single source of truth for how ShareMate behaves with and without a connection. It describes the **target** policy. Every rule below must be backed by a unit test or a Firestore rules test (see section 7). What the code does not do yet is listed in section 9, "Known gaps".

## 1. Principles

1. **Local first.** The UI never waits for the server. Reads come from the Firestore local cache. Writes are applied locally at once and queued by the SDK until the connection returns.
2. **Visible state.** Shared data shows one of: *synced*, *pending* (local write not yet confirmed) or *rejected* (the server refused it). A global banner shows *offline* and *syncing*. A rejection is announced only while the app process is alive; section 6 states the limit.
3. **One strategy per kind of data.** The table in 2.1 is the only place that says who wins. No feature adds its own exception.
4. **Block only what needs the network.** An action is disabled offline only if it needs a service outside Firestore, a server arbitration the client cannot do (uniqueness), or a Storage upload (Storage has no offline queue). A disabled action always shows an explanatory message, never a silent button.
5. **Idempotent retries.** Creating something is written so that replaying it cannot repeat work already done: same id, same payload. An increment is not idempotent, so application code never re-sends one; only the SDK queue replays it (2.3).

## 2. Conflict resolution

The four questions of the course are answered here: who wins on the same field (2.1, 2.2); what happens when an item is edited by one member and deleted, eaten or discarded by another (2.4, 2.5); which operations merge without conflict (2.3, 2.6); how the user sees the state of a change (section 4).

### 2.1 Merge strategy per field

| Data | Strategy |
|---|---|
| Item name, expiration date, category | The write that reaches the server last wins, field by field |
| Item quantity, edit form | The absolute value typed by the user; the write that reaches the server last wins |
| Item quantity, +/- buttons (optional feature) | `increment(delta)`; deltas add up; refused outside 1 to 9999 |
| Item status | The first terminal state wins: `ACTIVE` becomes `EATEN` or `DISCARDED`, and both are final |
| Item sharing | Only the owner changes it; the write that reaches the server last wins |
| Item deletion | Wins over any concurrent write to the same item |
| Expenses and settlements | Append-only ledger, see 2.6 |
| Chat messages | Append-only, immutable, see 2.7 |

"Last" always means the order of arrival at the server, never the time of the edit: an old offline edit that syncs late overrides a newer one.

### 2.2 Edits: changed fields only, all or nothing

- An edit is **one `update()`** that contains only the fields the user changed, plus `lastEditedBy` and `lastEditedAt`. Fields left untouched are never written, so they cannot overwrite another member's change.
- Two members editing different fields offline: both changes are kept. Two members editing the same field offline: the last arrival wins.
- The edit is **atomic**. If the server refuses it (item deleted, access lost, value out of range), nothing of it is applied, the author is told, and the local values revert to what the server holds.
- An item is never written with `set(..., merge)`: that would recreate an item another member deleted. Only `update()` is used on existing items.
- `lastEditedBy` and `lastEditedAt` are set by every change a user makes (form, status, sharing, +/- buttons). The automatic image lookup is not an edit and does not set them. Rules require `lastEditedBy == request.auth.uid` and `lastEditedAt == request.time`.
- After sync the UI shows "Edited by <member>". The attribution is per item, not per field: it says who touched the item last, not which field. While the write is pending, the time shown is the estimated one. Items saved before these fields existed show no attribution.
- The app does not detect or announce overwrites beyond this.

### 2.3 Quantity

- A quantity is an integer from 1 to 9999. It never reaches 0: finishing an item is done with *eaten*, *discarded* or *delete*.
- **Edit form:** sends the absolute value the user typed, only when it changed. Two members changing it offline: the last arrival wins.
- **+/- buttons (optional feature):** send `increment(+1)` or `increment(-1)`. Two members each using units of 6 eggs offline (-2 and -3) leave 1, not 3 or 4. A result below 1 or above 9999 is refused by the rules; the author sees "The quantity cannot go below 1" or "The quantity cannot go above 9999", and the local value reverts to the server value.
- When an absolute write and an increment meet, the order of arrival decides. This is accepted and documented.
- An increment is never re-sent by application code, and the UI offers no "retry" for it. The SDK queue is the only component that replays it.
- Items saved before the limit of 9999 existed keep their stored value; any change to the quantity must be in range.

### 2.4 Status

- Lifecycle: `ACTIVE` becomes `EATEN` or `DISCARDED`. Both are final. There is no restore: `ACTIVE` exists only at creation. A mistaken tap is prevented by a confirmation step, not corrected by an undo.
- Once an item is `EATEN` or `DISCARDED`, a write that changes its status is refused by the rules: it cannot become the other terminal value, and it cannot go back to `ACTIVE`. A write that repeats the stored value is accepted and changes nothing: the rules compare the stored and the new document, and cannot tell "`EATEN` written again" from "status not written". The app never re-sends a status write; only the SDK queue replays it. (An alternative exists and was not chosen: a marker field `statusChangedAt`, written with `serverTimestamp()` only when the status changes, and a rule that accepts a change of that field only while the item is `ACTIVE`. It would also refuse a same-value write and always show which member won, at the cost of one more field, one more rule, and a field every status writer must set. It can be adopted later without changing the rest of this policy.)
- **Concurrent `EATEN` and `DISCARDED`:** the first to reach the server wins. The later write is refused by the rules, because a status can change only while the item is `ACTIVE`. The later author sees "This item was already marked as eaten/discarded" and the local value reverts. Two members who both mark an item *eaten* both succeed: the second write changes nothing and nobody sees an error.
- **Explaining a refusal.** Every refusal by the rules reaches the app as the same permission-denied error, whether the item was already marked, deleted, or made personal. After a refused status write, the app reads the item from the server once. A terminal status gives "This item was already marked as eaten/discarded", a missing item gives "This item was deleted" (section 2.5), and a denied read gives "This item is no longer shared with you". If that read fails (for example the connection dropped again), the app shows the generic "could not update" message. The read is never retried.
- The chat activity message ("X ate it") is posted only after the server confirmed the status write. Its id is deterministic and does not contain the sender: it is made of the household, the item id and the type, and only the sender of the first message can rewrite it. Two members who both mark an item eaten therefore leave one message: the second member's write is refused, dropped and not retried. The name on the message is that of the member whose app posted first, which can differ from the member whose status write reached the server first.
- Editing another field of an eaten or discarded item is allowed and never changes its status.

### 2.5 Modified by one member, deleted or hidden by another

- **Deletion wins.** A write to an item that no longer exists is refused by the server. The author is told "This item was deleted", and the local copy disappears.
- Deleting a missing item is a harmless no-op, so deleting twice is safe.
- **Made personal while edited.** If the owner changes a shared item to personal while another member edits it offline, that edit is refused (permission denied). The author sees "This item is no longer shared with you", and the item disappears from their list, as for a deletion.
- Item deletion is final: there is no trash.

### 2.6 Expenses and settlements: an append-only ledger

*Delivered in phase 2 (section 8.2). Until then, expenses and settlements are written online only (section 3).*

- A client creates an expense or a settlement with a client-generated id. The creation is create-only: the rules never accept an update as a replay, so `createdAt` is checked against `request.time` once and never moves. When the outcome of a creation is uncertain, the client reads the document by its id. If it exists, the creation is done and nothing is rewritten, even if the author has edited or voided it since. If it does not exist and no write is pending, the same id and payload are created again. This follows the create-only marker pattern of `inventorySubmissions`.
- Balances are always derived from the list of expenses and settlements, on every device, never stored or edited. A balance computed while a write is pending is labelled *provisional*.
- Expenses store `totalAmountCents` and the list of participants. The equal split is computed from them by one shared function. The order of the members is the order of their user ids, the sort the purchase preview (`PurchaseReview`) already uses and which stays the single implementation; it is never the household's member order, which changes when someone leaves or returns. The remainder cents go to the first members in that order. Every device reaches the same shares.
- Expenses saved before this change store explicit `shares`; the balance calculator keeps reading them.
- Only the author (the payer) can edit or void their expense. Only the payer can void their settlement. Voiding sets `voidedAt`; a voided record is excluded from balances and can be restored by the same author.
- Settlements have no debt ceiling: paying more than the debt flips the balance. This is a declared reimbursement, not a bank transfer. The UI warns when a settlement is larger than the debt it computes, and lets the user continue.
- The balance calculator ignores any invalid record (non-positive total, unknown participant, empty participants) and flags it as invalid instead of failing. One bad record never breaks the household balances. Its author can fix or void it.
- Limit: the recipient of a settlement cannot dispute it. Only the payer can void it.

### 2.7 Chat

- Text messages are created by the sender with a client-generated id and `serverTimestamp()`. The send does not wait for the server: the message appears at once as pending, with an estimated time and a sending indicator.
- Messages are immutable and are never deleted by clients.
- Order is by server timestamp. A message sent offline gets its timestamp when it syncs, because the rules require `timestamp == request.time`; it may therefore move among newer messages. This is expected.
- Incident messages (photo and description) are online only (section 3).

### 2.8 Who can change which item, and user settings

- A personal item can be read, edited and deleted only by its owner.
- A shared item can be read, edited and deleted by any current member of the household.
- Only the owner can change the sharing of an item, offline or online. Ownership and household never change.
- A member who left the household while offline sees their pending writes refused when the connection returns (state *rejected*, section 4).
- User settings are written without waiting for the server. When they cannot be read (for example the expiry reminder preferences), the app falls back to default values. Every feature reads a setting through the same function, so the same boundary rule applies everywhere, and the boundary values are tested.

## 3. What is blocked offline

| Action | Why | What the user sees |
|---|---|---|
| Create or join a household | Invite codes need a transaction and a server check | Disabled with an explanation |
| Change the display name (pseudo) | Uniqueness needs a server arbiter | Disabled with an explanation |
| Save the public profile at sign-up | Transaction; sign-up is already online | Part of sign-up |
| First sign-in or sign-up | Needs the authentication service | "Needs a connection"; an already signed-in user keeps using the app offline |
| Upload a photo (profile, item) | Storage has no offline queue | Disabled with an explanation; skipping a photo step is always possible |
| Incident message (photo and description) | The photo goes to Storage, and the message is posted only once the photo is confirmed uploaded | Disabled with an explanation. By decision, incident messages are not made available offline |
| Image lookup for an item | External web service and a server transaction | Automatic and best effort: the item is saved without an image. Where the user starts a search: "Needs a connection" |
| Product lookup by barcode | External web service | "Needs a connection"; the product can still be entered by hand |
| Recipes | Reads the server | "You are offline" |
| Receipt cloud backup (receipt and photo) | Transaction and Storage upload | Runs as a background job when the connection returns; the user never waits for it |
| Write an expense or a settlement | Until phase 2 (section 8.2) | "Needs a connection"; balances stay readable from the cache |

Everything else works offline: adding, editing, eating, discarding, sharing and deleting items; chat text messages; user settings; and reading all shared data from the cache. Data that cannot be refreshed stays readable from the cache with its last update time.

## 4. Sync status the user sees

| State | Meaning | Display |
|---|---|---|
| Synced | Server confirmed | Nothing, or a check mark |
| Pending | Local write not yet confirmed | Pending indicator on the item, expense, settlement or message |
| Rejected | The server refused the write | Message with the reason; the local value reverts |
| Offline | No connection | Global banner |
| Syncing | Online, with at least one pending write | Global banner |

### 4.1 Where the state comes from

- **Pending:** the `hasPendingWrites` metadata of each Firestore document or snapshot. The indicator appears after a short delay, so it does not flash on every write made while online.
- **Offline banner:** Firestore gives no direct online flag, so the app combines the Android network state with the snapshot metadata (`isFromCache`). One class owns this decision and is injected where needed; no screen decides on its own.
- **Local cache:** the Firestore persistent cache is enabled explicitly, with a fixed size defined once as a named constant, so cached data and pending writes survive a restart. The configuration is applied in one place that runs before any Firestore use in every entry point, background workers included. Pending writes are never evicted; when the size limit is reached, only cached documents that are not pending are removed.
- **Rejected:** a refusal is reported to the user only while the app process is alive. See section 6 for the limit.

## 5. Security rules

Validated on the server, never trusted from the client:

- **Author ids** against `request.auth.uid` (`ownerId`, `paidBy`, `payerId`, `senderId`, `lastEditedBy`).
- **Timestamps** against `request.time` (`createdAt`, `lastEditedAt`, `serverTimestamp()`).
- **Items:** quantity is an integer from 1 to 9999 (an increment is checked on its result); a status can change only while the item is `ACTIVE`, so a terminal status never changes, and a write that repeats the stored status is accepted and changes nothing; ownership and household never change; only the owner changes the sharing; every change except the automatic `image` field carries `lastEditedBy` and `lastEditedAt`; items saved before these fields existed stay valid.
- **Ledger:** the author and every participant belong to the household; amounts are positive and capped (`MAX_PURCHASE_CENTS`); participants are non-empty; edit or void only by the author, and updates may touch only the allowed fields; creation is create-only, an update is never accepted as a replay, and `createdAt` is checked against `request.time` at creation.
- Because rules cannot sum values, correctness of shares rests on the stored data being only the total and the participants, with shares computed on read.

## 6. Failure behaviour

| Dependency | Behaviour |
|---|---|
| No connection | Writes are queued by the SDK and shown as pending; reads come from the cache |
| Server refuses a write | State becomes *rejected* with a message; the app does not retry it |
| App killed with pending writes | The persistent cache keeps them and replays them at the next launch |
| Retry after an uncertain outcome | Creations: same id and same payload, never a new id. Increments: never re-sent by the app; only the SDK queue replays them |
| Settings cannot be read | Fall back to default values |
| Invalid record in the ledger | Excluded from balances and flagged; balances are still computed |
| Deleted while edited | Deletion wins; the editor is notified |
| Eaten and discarded at the same time (different values) | The first to reach the server wins; the later write is refused and its author notified |
| Eaten by two members (same value) | Both writes are accepted and the second changes nothing; one chat message is left (section 2.4) |
| The read that explains a refused status write fails | The generic "could not update" message is shown; the read is not retried |
| Made personal while edited, or member removed while offline | Pending writes are refused when the connection returns |
| Quantity out of range after an increment | Refused by the rules; the author sees why; the local value reverts |
| Refusal after the app was closed | Limit: the pending write is replayed and refused at the next launch, and the value silently reverts because no one is waiting for the result. The user sees the final server value and its "Edited by" attribution |
| Photo upload fails or is offline | A photo step can be skipped; nothing is queued. An incident message needs its photo, so it is not sent and the user is told it needs a connection |
| Chat sender name out of date in the local cache | The rules refuse the message, because its `senderName` must equal the name in the server profile. The app refreshes the profile from the server and tells the user the message was not sent; it does not retry it |
| Sign-out with pending writes | The SDK keeps the writes of each account apart: they are not sent under another account, and are sent when the same account signs in again. The app never clears the cache |

## 7. Tests that prove the policy

Each line becomes at least one test, including boundary values. Conflict tests run against the Firebase emulator, with a second writer simulated as the other client. Firestore rules tests are instrumented tests (`androidTest`) that run against the same emulator.

- An edit writes only the changed fields, in one `update()`; untouched fields are never written.
- Different fields edited offline are both kept; same field: the last arrival wins.
- An edit refused by the server applies nothing and reverts all its fields.
- Quantity, edit form: the absolute value is written; boundary values 0, 1, 9999 and 10000 (0 and 10000 refused).
- Quantity, +/- buttons: two `increment(-1)` give -2 in total; a result below 1 or above 9999 is refused; an increment is never re-sent by the application.
- Status: `ACTIVE` to `EATEN` and `ACTIVE` to `DISCARDED` are allowed; `EATEN` to `DISCARDED`, `DISCARDED` to `EATEN` and a terminal status back to `ACTIVE` are refused; a write that repeats the stored status is accepted and changes nothing; editing another field never changes the status.
- Status conflict: two clients write different terminal statuses; the first to arrive wins, and the other is refused and reverts to the winner's value.
- Refusal reason: after a refused status write the app reads the item from the server; a terminal status, a missing item and a denied read each give their own message (already marked, deleted, no longer shared), and a failed read gives the generic message without a retry.
- Chat activity: it is posted only after a confirmed status write; its id does not depend on the sender, so two members marking the same item eaten leave one message, and the second sender's write is refused and not retried.
- A write on a deleted item reports "deleted"; deleting twice is safe; an item is never recreated by an edit.
- An item made personal while another member edits it: the edit is refused and the item disappears from that member's list.
- A member removed while offline sees the write refused on reconnection.
- A write queued before a sign-out is not sent under another account, and is sent when the same account signs in again.
- `lastEditedBy` and `lastEditedAt`: refused when the uid is not the caller's or the time is a client time; items without these fields are still readable; a pending item shows an estimated time.
- A creation with an uncertain outcome is resolved by reading the document by id: a finished creation is never rewritten, `createdAt` never moves, and an author's edit or void before the check does not turn it into a rejection.
- Balances: derived, provisional while pending, invalid records ignored and flagged, voided records excluded, restored records included, expenses with stored `shares` still read.
- Equal split: remainder distribution in user id order, identical to `PurchaseReview`, one participant, many participants, total of 1 cent.
- Chat: sending does not wait for the server, the pending indicator appears, the order is stable after sync.
- Chat sender name: a message whose `senderName` differs from the server profile is refused; the app refreshes the profile, reports that the message was not sent, and does not retry it.
- Settings: writes do not wait for the server; settings that cannot be read fall back to default values, through the single shared function, with its boundary values.
- Blocked actions are disabled with a message when offline and enabled when online.
- Connectivity: the banner follows the network state and `isFromCache`; one class decides.
- Cache: the configuration is applied before any Firestore use in the activity and in background workers.
- Firestore rules, allowed and refused cases: author id, timestamps, household membership, amount cap and positivity, author-only edit and void, forbidden field changes, status transitions, quantity range, increments on quantity.

## 8. Decision records

### 8.1 Items

| Decision | Chosen | Why |
|---|---|---|
| Concurrent `EATEN` and `DISCARDED` | The first terminal state wins, enforced by the rules | Deterministic, works offline, and avoids two contradictory chat messages |
| Status write with the same value on a terminal item | Accepted as a harmless no-op (a marker field `statusChangedAt` would make it refusable; not chosen) | The rules compare the stored and the new document, so they cannot tell a repeated write from an untouched field. The marker costs one more field and one more rule, and every status writer must set it |
| Quantity 0 | Does not exist; the minimum is 1 | Eating or discarding removes the whole item, whatever its quantity |
| Edit with several fields | One atomic `update()` with the changed fields only | One write, one state, one message; no half-applied edit |
| Changing the sharing offline | Allowed | The owner is immutable, so the client can predict the outcome; blocking would break "fully usable offline" |
| Restoring an eaten or discarded item | Not supported | Keeps terminal states final and avoids new conflicts |
| Quantity | Edit form writes the absolute value; optional +/- buttons use `increment` | A form means "set to X", a button means "add or remove one" |
| Chat text and user settings offline | Queued, never awaited | Nothing in them needs the server |
| Incident messages offline | Not supported; online only | The photo goes to Storage, which has no offline queue, and the message is posted only once the photo is confirmed uploaded |

### 8.2 Expenses and settlements (F1)

**Decision: direct client writes (F1).** Expenses and settlements are written by the client straight into Firestore, like items and chat. The SDK queues the write offline and replays it when the connection returns. The Cloud Functions `recordExpense` and `recordSettlement` stop being the only writers and are removed once nothing uses them.

**Sequencing.** F1 is delivered after the item, chat, sync-status and cache work (phase 1). Until it is delivered, expenses and settlements are written online only through the Cloud Functions, and balances are already derived from the cache. The functions stay until every caller has moved.

**Options considered:**

| Option | Description | Why not chosen |
|---|---|---|
| F1 (chosen) | Client writes directly; rules validate author, membership, amount and time; shares are computed on read | |
| F2 | Own local queue in front of the Cloud Function | Duplicates what the Firestore SDK already does (queue, replay, order); more code and more failure cases to test |
| F3 | Client writes a request, a Cloud Function validates and copies it into the ledger | Two collections and late rejections; its main benefit, the debt ceiling, cannot be applied fairly to concurrent offline writes |
| F4 | Finances online only, readable from the cache | Does not meet "fully usable offline"; kept as the interim state until phase 2 |

**What F1 gives up, on purpose:**

- The debt ceiling on settlements. It needs a read of the whole ledger in one transaction, which offline clients cannot do. Overpaying flips the balance; the payer can void the record, and the UI warns first.
- The server-side check that shares sum to the total. Replaced by construction: only the total and the participants are stored, and one shared function computes the equal split.
- The atomic update of a stored balance. Balances are not stored, they are derived from the ledger.

**What the rules still enforce (section 5):** author id against `request.auth.uid`, household membership of the author and the participants, positive and capped amounts, non-empty participants, timestamps against `request.time`, edit and void by the author only.

**Residual risk:** a household member can still declare a false expense in their own name. This is the same trust level as before; the record is a declaration, not a proof of payment.

## 9. Known gaps (to align with this policy)

**Items**

- `updateItem` writes the name, quantity and expiration date on every edit. It must write only the changed fields, like it already does for sharing and category.
- Items have no `lastEditedBy` or `lastEditedAt`: rules, every writer, the parser and the "Edited by" display.
- The status rule accepts any transition. It must allow a status change only from `ACTIVE`; a write that repeats the stored status stays accepted.
- A refused status write shows one generic message. The app must read the item from the server after the refusal to name the reason (section 2.4).
- The chat activity id contains the sender id (`stableActivityId` in `FirebaseChatRepository`), so two members marking the same item eaten leave two messages. It must be made of the household and the activity id (item id and type) only.
- `addItem` waits for the server (`set(...).await()`), so adding an item offline never completes. It must follow the queued-write pattern already used by `updateItem` and `addItems`. The legacy server-confirmed `deleteItem` has the same issue; use the queued `deleteItemQueued`.
- The item list shows no pending indicator. `pendingWriteIds` is computed in `observeFridgeSync` but is used only to replay chat activities.
- The optional +/- buttons do not exist.
- Eating and discarding do not ask for confirmation, and there is no undo: `FridgeProductCard` calls `onStatusChange` directly, while deletion asks first (`requestRemoval` and `confirmRemoval` in `FridgeScreen`).

**Chat and settings**

- Sending a text message waits for the server (`set(...).await()` in the chat repository). It must be queued, with a sending indicator.
- User settings writes (expiry reminders) wait for the server. They must be queued.

**Finances (phase 2)**

- Expenses and settlements are written only by Cloud Functions, and the client rules deny writes. They must move to direct client writes with the rules of section 5. Callers to migrate: `ReceiptSynchronization`, `InventorySaveViewModel`, `SettlementViewModel`.
- The purchase journal and the `expenseSubmissions` marker must be migrated without losing purchases already pending.
- Expenses store `shares` today and the ledger parser is strict; the new shape (participants, `voidedAt`, author fields) must stay compatible with existing documents.
- Balances are already derived from the cache: `FirestoreHouseholdFinanceRepository` publishes cached ledgers with `isSynced` false and the screen says they are waiting for the server. They show as offline only when the cache is empty, which is intended. What remains: `FirestoreHouseholdExpenseRepository` still waits for a server-confirmed snapshot; no class in the app uses it today, so it must follow the same rule before anything does.
- Settlements are immutable today: there is no void.
- The UI does not warn when a settlement exceeds the debt.

**Sync status and blocked actions**

- The state *rejected* has no common display: a refused write is reported by a generic message of its own feature (for example `fridge_status_failed`). The messages that name the reason in sections 2.3 and 2.5 (quantity limits, deleted, no longer shared) do not exist in the string resources.
- The actions of section 3 were never checked offline. Their messages exist only in part, and mostly as failures shown after an attempt (for example `settings_pseudo_save_failed`, `recipes_offline`); the app has no network state to disable an action in advance.

**Infrastructure**

- No explicit Firestore cache configuration exists. The SDK default already keeps a persistent cache on Android, so pending writes survive a restart today. What is missing is an explicit size, defined once as a named constant, and one place that applies it before any Firestore use in the activity and in the workers. The app has no `Application` class for it.
- There is no single class deciding the offline banner, and the app never reads the Android network state (only WorkManager network constraints exist).
