<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
<!-- Co-authored-by: Claude <noreply@anthropic.com> -->
<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Offline and online policy

This document is the single source of truth for how ShareMate behaves with and without a connection. It describes the **target** policy. Every rule below must be backed by a unit test or a Firestore rules test (see section 7). What the code does not do yet is listed in section 9, "Known gaps".

## 1. Principles

1. **Local first.** The UI never waits for the server. Reads come from the Firestore local cache. Writes are applied locally at once and queued by the SDK until the connection returns.
2. **Visible state.** Shared data shows one of: *synced*, *pending* (local write not yet confirmed) or *rejected* (the server refused it). A global banner shows *offline* and *syncing*. A rejection is announced only while the app process is alive; section 6 states the limit.
3. **One strategy per kind of data.** The table in 2.1 is the only place that says who wins. No feature adds its own exception.
4. **Block only what needs the network.** An action is blocked offline only if it needs a service outside Firestore, a server arbitration the client cannot do (uniqueness), or a Storage upload (Storage has no offline queue). The last column of section 3 says, for each one, whether the button is disabled in advance with an explanatory message or whether the failure is explained after the attempt. The second is accepted for now (decision taken in the audit of the actions blocked offline); a silent button, or a wait that never ends, is not.
5. **Idempotent retries.** Creating something is written so that replaying it cannot repeat work already done: same id, same payload.

## 2. Conflict resolution

The four questions of the course are answered here: who wins on the same field (2.1, 2.2); what happens when an item is edited by one member and deleted, eaten or discarded by another (2.4, 2.5); which operations merge without conflict (2.3, 2.6); how the user sees the state of a change (section 4).

### 2.1 Merge strategy per field

| Data | Strategy |
|---|---|
| Item name, expiration date, category | The write that reaches the server last wins, field by field |
| Item quantity, edit form | The absolute value typed by the user; the write that reaches the server last wins |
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
- `lastEditedBy` and `lastEditedAt` are set by every change a user makes: creating an item (manually or from a receipt), the form, the status and the sharing. They are written in the same `create` or `update()` as the change, with the caller's uid and `serverTimestamp()`. The image-only update (the automatic lookup and the personal photo) is not an edit and does not set them, and neither does a deletion. With nobody signed in, the app sends nothing and reports the write as rejected. Rules require `lastEditedBy == request.auth.uid` and `lastEditedAt == request.time`.
- `lastEditedAt` and `statusChangedAt` are two fields with two purposes. `statusChangedAt` is written only by a status change, to refuse a repeated status; `lastEditedAt` is written by every user change, to say who touched the item last. A status change writes both, each checked against `request.time`.
- The edit dialog of an item shows "Edited by <member>" with the absolute date and time (device language and time zone); the fridge card does not. The attribution is per item, not per field: it says who touched the item last, not which field. The current user reads "you". A member whose name is not available (a former member, or a name not loaded) reads "a former member", never a raw identifier. While the write is pending, the time shown is the estimated one. An author without a time is shown without it. Items saved before these fields existed, or without an author, show nothing.
- The app does not detect or announce overwrites beyond this.

### 2.3 Quantity

- A quantity is an integer from 1 to 9999. It never reaches 0: finishing an item is done with *eaten*, *discarded* or *delete*.
- **Edit form:** sends the absolute value the user typed, only when it changed. Two members changing it offline: the last arrival wins.
- There are no +/- buttons: a quantity changes only through the edit form, so every quantity write is an absolute value.
- Items saved before the limit of 9999 existed keep their stored value; any change to the quantity must be in range.

### 2.4 Status

- Lifecycle: `ACTIVE` becomes `EATEN` or `DISCARDED`. Both are final. There is no restore: `ACTIVE` exists only at creation. A mistaken tap or swipe (swipe left for eaten, right for thrown away) cannot be corrected: there is no confirmation step and no undo, which is an accepted limit.
- Once an item is `EATEN` or `DISCARDED`, a status write is refused by the rules, including one that repeats the stored value: it cannot become the other terminal value, it cannot go back to `ACTIVE`, and it cannot be written again. The rules compare the stored and the new document, so a repeated value is invisible to them. To make it visible, every status change also writes a marker field `statusChangedAt` with `serverTimestamp()`. The rules accept a status change, and a change of that field, only while the item is `ACTIVE`, and the marker must equal `request.time`. A repeated status carries a new marker, so it is refused. The marker is written only by a status change, never by another edit. A status change without the marker is refused, and so is a marker that is not the server time. Items saved before the marker existed stay valid and editable; only a status change needs it. Limit: a write that repeats the stored status without a marker looks like any other edit to the rules, so it is accepted and changes only the attribution; the app never sends it and it posts no chat message. The app never re-sends a status write; only the SDK queue replays it.
- **Concurrent status writes:** the first to reach the server wins, whether the two members chose different statuses or the same one. The later write is refused by the rules, because a status and its marker can change only while the item is `ACTIVE`. The later author sees "This item was already marked as eaten/discarded" and the local value reverts. The attribution (`lastEditedBy`, `lastEditedAt`, section 2.2) stays with the winner, because the refused write changes nothing.
- **Explaining a refusal.** A refused status write is explained as in section 2.5, with one more case: when the item is readable and its status is terminal, the author sees "This item was already marked as eaten/discarded".
- The chat activity message ("X ate it") is posted only after the server confirmed the status write, so only the member who won posts it, and its name is the winner's. Its id is deterministic and does not contain the sender: it is made of the household, the item id and the type, and only the sender of the first message can rewrite it. This is a second safeguard, for two posts that race: the second activity is skipped when the message already exists (the post checks the id first), refused by the rules and not retried if both apps post before either message is visible, and kept in the durable store for a later attempt if the existence check fails for a transient reason. A message kept in the store, or whose send failed for a transient reason, is tried again at the next fridge snapshot (for example when the connection returns) and at the next launch, so it does not wait for a restart. An app older than the rule that refuses status changes on finished items still puts the sender in the id, so its message would be another document, but its status write is refused by the attribution rule (section 5), so it never confirms a status and posts nothing.
- Editing another field of an eaten or discarded item is allowed and never changes its status. For example, a member changes an item from shared to personal offline after another member ate it: the edit is accepted when it arrives, no write is refused, nobody is told, and the item leaves the active list because of its status. The rules do not refuse an edit of a finished item.

### 2.5 Modified by one member, deleted or hidden by another

- **Deletion wins.** A write to an item that no longer exists is refused by the server. The author is told "This item was deleted", and the local copy disappears.
- Deleting a missing item is a harmless no-op, so deleting twice is safe.
- **Made personal while edited.** If the owner changes a shared item to personal while another member edits it offline, that edit is refused (permission denied). The author sees "This item is no longer shared with you", and the item disappears from their list, as for a deletion.
- **Explaining a refusal.** Every refusal by the rules reaches the app as the same permission-denied error, whether the item was deleted, made personal or, for a status write, already marked. After a refused item write (edit, status change or sharing change), the app reads the item from the server once. A missing item gives "This item was deleted", and a denied read gives "This item is no longer shared with you". If that read fails (for example the connection dropped again), does not answer within 5 seconds, or none of these cases applies, the app shows the generic message of that write. The read is never retried, and the revert of the local value never waits for it. Every message names the item. Refusals that arrive together share one notice per reason, so a later refusal never replaces an earlier one. A refused creation is not explained this way: it keeps its own notice, because an item that was never created would wrongly read as deleted.
- Item deletion is final: there is no trash.

### 2.6 Expenses and settlements: an append-only ledger

*Delivered in phase 2 (section 8.2), in two flows. Debts owed to you (an expense written by the creditor), the edit and void of an expense, and settlements with their void are direct Firestore writes: the SDK queues them offline and replays them when the connection returns. The expense of a shared receipt is not: `FirestoreReceiptExpenseRepository.recordExpense` first reads the expense and its submission marker, and needs both answered by the server with no pending write, before it commits its batch. Offline, those reads come from the cache, so the batch is not queued by the SDK. `InventorySaveViewModel` keeps the uncertain expense in the durable submission store and retries it with the same id (after 5 s, doubling up to 60 s, and by the receipt sync worker) until the server confirms or refuses it. Until then the expense is not in the ledger and not in the balances. The two legacy callables that wrote expenses and settlements are removed.*

- A client creates an expense or a settlement with a client-generated id. The creation is create-only: the rules never accept an update as a replay, so `createdAt` is checked against `request.time` once and never moves. When the outcome of a creation is uncertain, the client reads the document by its id. If it exists, the creation is done and nothing is rewritten, even if the author has edited or voided it since. If it does not exist and no write is pending, the same id and payload are created again. This follows the create-only marker pattern of `inventorySubmissions`.
- Balances are always derived from the list of expenses and settlements, on every device, never stored or edited. A balance computed while a write is pending is labelled *provisional*, except that a manual debt the server has not confirmed stays out of it (see *Several debts offline* below).
- Expenses store `totalAmountCents` and the list of participants. The equal split is computed from them by one shared function. The order of the members is the order of their user ids, the sort the purchase preview (`PurchaseReview`) already uses and which stays the single implementation; it is never the household's member order, which changes when someone leaves or returns. The remainder cents go to the first members in that order. Every device reaches the same shares.
- Expenses saved before this change store explicit `shares`; the balance calculator keeps reading them.
- Only the author (the payer) can edit or void their expense. Only the payer can void their settlement. Voiding sets `voidedAt`; a voided record is excluded from balances and can be restored by the same author.
- Settlements have no debt ceiling: paying more than the debt flips the balance. This is a declared reimbursement, not a bank transfer. The UI warns when a settlement is larger than the debt it computes, and lets the user continue.
- The balance calculator ignores any invalid record (non-positive total, unknown participant, empty participants) and flags it as invalid instead of failing. One bad record never breaks the household balances. Its author can fix or void it.
- Limit: the recipient of a settlement cannot dispute it. Only the payer can void it.
- **Manual debts** ("I owe Inge CHF 50", "Inge owes me CHF 50") are expenses whose `paidBy` is the creditor. The current app records a creditor's new debt as an ordinary expense. The creditor is both payer and author, so the direct-write rules apply and the expense works offline. A debtor can record, correct or delete a debt offline through the manual-debt queue. The queue sends the request to `recordManualDebt` or `changeManualDebt` when the connection returns, and balances reflect it after the function writes it (section 8.2).
- **Several debts offline.** Debts waiting for the server never block the next one. A creditor debt is its own Firestore write with its own id, so any number can wait in the SDK queue. A debtor debt is its own WorkManager work, named after the debt id and tagged with the household and the account; a refused debt fails alone and the others still sync. Only a second change of the *same* debt is refused while its first change is pending, and its Edit and Delete buttons are disabled until then. Balances show the number of debts waiting, in a banner of its own: a refusal is shown next to it and never hides the debts still waiting. Work queued by an older app (one untagged slot per account and household, which names no debt) counts as pending too, and while it is unfinished it holds back every change of an existing debt, since it may touch any of them; new debts are still accepted. A debt stays out of the balance until the server confirms it, whichever side records it: the one a debtor queues (confirmed by the function, section 8.2) and the one a creditor writes straight to Firestore ("owes me"). The app remembers the ids of its own unconfirmed creditor debts and leaves them out of the balance, so the two kinds behave the same; receipts and edits made offline stay provisional. This list lives in memory: if the app is killed offline, an unconfirmed creditor debt, still queued by the SDK, shows again as provisional until the server confirms it.
- **Empty cache.** A household whose cache holds no expense and no settlement shows a balance of zero with no debt, flagged *cached* (`settlement_cached_balances`), and manual debts can be added. The SDK cannot tell an empty server ledger from a cache that never synced, so the zero is provisional: the server ledger replaces it as soon as it answers. The *offline* message is kept for the case where no ledger has been read at all within 10 seconds.
- **Two members adding debts offline (A and B).** Creating never conflicts: each debt has its own random id, the ledger is append-only and the balance is recomputed from the list, so both devices reach the same balance whatever the arrival order. A debt is refused only for a reason that holds on the server, for example the author left the household, and then only that debt is reported.
- **A change against a payment (A and B).** The order of arrival at the server decides. `changeManualDebt` refuses a correction or deletion with `failed-precondition` when a payment was recorded after the debt; the author sees the conflict message (`manual_debt_conflict`) and nothing is changed. When the deletion arrives first, a payment made offline against that debt is kept and becomes an overpayment, as for any settlement (no debt ceiling, section 8.2); its payer can void it. The rules cannot read the whole ledger, so they cannot prevent this case.
- The new ledger shape keeps `authorId` to identify who recorded an expense separately from `paidBy`. The balance reader uses it, and the retained functions can preserve the debtor as author of a function-written debt. For direct client writes, both fields must name the signed-in payer.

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
- User settings are written without waiting for the server. When they cannot be read (for example the expiry reminder preferences), the app falls back to default values. Every feature reads a setting through the same function, so the same boundary rule applies everywhere, and the boundary values are tested. The one exception is the screen that edits the setting: it hides its controls and offers a retry instead of showing the defaults, so nothing is saved on top of values the user never saw. A refused setting write is reported while that screen is open and is never retried.

## 3. What is blocked offline

| Action | Why | What the user sees |
|---|---|---|
| Create or join a household | Invite codes need a transaction and a server check: creating writes the household, its invite code and the profile link in one transaction, and joining reads the code on the server and adds the member in one transaction, then reads the household from the server (a non-member cannot read it before). Both need the server and queue nothing | Disabled with an explanation (`household_offline`), shared by both screens. The wait is bounded (10 s) and a failure shows `household_generic_error` (an unknown code shows `invalid_invite_code`) |
| Leave a household | Needs server reads and a membership check: the memberships and the private-household rule are read from the server, then removed in a transaction, which needs the server and queues nothing | Disabled with an explanation, in Settings and in the confirmation; Cancel stays usable. The wait is bounded (10 s) and a failure shows `leave_household_failed` |
| Change the display name (pseudo) | Uniqueness needs a server arbiter | Not disabled in advance: the save is tried and a failure shows `settings_pseudo_save_failed` (accepted by decision) |
| Save the public profile at sign-up | Transaction; sign-up is already online | Part of sign-up |
| First sign-in or sign-up | Needs the authentication service | "Needs a connection"; an already signed-in user keeps using the app offline |
| Upload a photo (item) | Storage has no offline queue | The personal photo button is disabled with an explanation (`personal_photo_offline`); the item is saved with the default image |
| Upload a photo (profile) | Storage has no offline queue | Not disabled in advance: the upload is bounded by a timeout and a failure is reported; the previous photo is kept and the photo step can always be skipped (accepted by decision) |
| Incident message (photo and description) | The photo goes to Storage, and the message is posted only once the photo is confirmed uploaded | Send is disabled with a banner (`incident_report_offline`); the description and the photo stay editable, so the report can be prepared offline. By decision, incident messages are not made available offline |
| Image lookup for an item | External web service and a server transaction | Automatic and best effort: the item is saved without an image. Where the user starts a search: "Needs a connection" |
| Product lookup by barcode | External web service | Not disabled in advance: a failed lookup shows `barcode_lookup_failed`, and the product can still be entered by hand |
| Recipes | Live suggestions and details require the callable/provider | Offline feedback (`recipes_offline`). The latest batch of suggestions is kept on the device as previews (title, image and retrieval time only, no ingredients, counts or instructions) and shown with `recipes_offline_previews`. Details are never stored on the device: the server keeps the details it generated, but the app reads them only through the callable, so opening one offline shows `recipes_details_online_only` |
| Receipt cloud backup (receipt and photo) | Transaction and Storage upload | Runs as a background job when the connection returns; the user never waits for it |
| Record, correct or delete a debt you owe (manual debt) | Written by a Cloud Function, also after phase 2 (section 8.2) | Queued on the device, one request per debt, and sent when the connection returns; the debt shows in the balances once the function confirms it, and a refusal is reported then. Several debts can wait at once |
| Record a debt owed to you ("owes me") | Nothing: it is a direct Firestore write | Accepted at once and queued by the SDK, one write per debt; it stays out of the balance until the server confirms it, the banner counts it, and a refusal is reported then |

Everything else works offline: adding, editing, eating, discarding, sharing and deleting items; chat text messages; user settings; recording a debt owed to you, editing and voiding an expense, and recording and voiding a settlement (direct Firestore writes, queued by the SDK and shown as pending; section 2.6 says what they do to the balances); saving a receipt, whose shared expense is not queued by the SDK but kept in the durable submission store and retried until the server answers (section 2.6); and reading all shared data from the cache. Data that cannot be refreshed stays readable from the cache with its last update time.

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
- **Offline banner:** Firestore gives no direct online flag, so the app combines the Android network state with the snapshot metadata (`isFromCache`). One class owns this decision and is injected where needed; no screen decides on its own. `SyncStatusMonitor` publishes `Online`, `Syncing` or `Offline`. Offline shows after 2 s of continuous network loss, so a brief drop never flickers; syncing shows after the same short delay as the pending indicator. If the network state cannot be read, the metadata alone decides. The pending writes come from the active listeners (the fridge first) and from `waitForPendingWrites()`, asked at launch and at each reconnection, which covers the writes already queued then (kept from a previous run, or made offline). A write made later, while online, on a document that no listener observes is not seen; this is a known limit (section 9), accepted: the follow-up that would have fixed it was closed without a fix.
- **Local cache:** the Firestore persistent cache is enabled explicitly, with a fixed size defined once as a named constant, so cached data and pending writes survive a restart. The configuration is applied in one place that runs before any Firestore use in every entry point, background workers included. Pending writes are never evicted; when the size limit is reached, only cached documents that are not pending are removed.
- **Rejected:** a refusal is reported to the user only while the app process is alive. See section 6 for the limit.

## 5. Security rules

Validated on the server, never trusted from the client:

- **Author ids** against `request.auth.uid` (`ownerId`, direct-expense `authorId`, settlement `payerId`, `senderId`, `lastEditedBy`). New direct expenses also require `paidBy == authorId`; a function-owned "I owe" debt may have a different payer.
- **Timestamps** against `request.time` (`createdAt`, `lastEditedAt`, `serverTimestamp()`).
- **Items:** quantity is an integer from 1 to 9999; a status can change only while the item is `ACTIVE`, so a terminal status never changes; every status change of an existing item (an update) carries `statusChangedAt` equal to `request.time`, and that field can change only while the item is `ACTIVE`, so a repeated status is refused too; a status change without the marker is refused, items saved before the marker existed stay valid and editable, and a write that repeats the stored status without a marker is invisible to the rules and changes nothing but the attribution; the marker rule covers updates only: a creation accepts any valid status and a timestamp marker, so an item can be created already finished (the app always creates `ACTIVE` items); ownership and household never change; only the owner changes the sharing; every creation and every update, except one that changes the `image` field and nothing else (the automatic lookup and the personal photo; an update that repeats stored values is not one), carries `lastEditedBy` equal to `request.auth.uid` and `lastEditedAt` equal to `request.time`, and a missing, null or wrongly typed value is refused; a deletion carries nothing, and the Cloud Functions bypass the rules; items saved before these fields existed stay valid and readable, and their next edit adds the fields; a status change carries `statusChangedAt` and `lastEditedAt`, each equal to `request.time`.
- **Ledger:** the author, payer and every participant belong to the household; amounts are positive and capped (`MAX_PURCHASE_CENTS`); participants are non-empty. A new direct expense requires `authorId == paidBy == request.auth.uid`, and clients cannot write any expense whose id begins `manual-debt-`. Direct edit or void belongs only to that authenticated author and payer; updates may touch only the allowed fields. Creation is create-only, an update is never accepted as a replay, and `createdAt` is checked against `request.time` at creation. Members can still read function-owned and legacy records.
- Because rules cannot sum values, new direct expenses store only the total and the participants, with shares computed on read. Historical function-owned `shares` records remain readable.

## 6. Failure behaviour

| Dependency | Behaviour |
|---|---|
| No connection | Writes are queued by the SDK and shown as pending; reads come from the cache |
| Server refuses a write | State becomes *rejected* with a message; the app does not retry it |
| App killed with pending writes | The persistent cache keeps them and replays them at the next launch |
| Retry after an uncertain outcome | Creations: same id and same payload, never a new id |
| Settings cannot be read | Fall back to default values |
| Invalid record in the ledger | Excluded from balances and flagged; balances are still computed |
| Empty cache, no ledger confirmed yet | A zero balance with no debt, flagged *cached*; manual debts can be added; replaced by the server ledger when it answers |
| One of several pending manual debts is refused | Only that debt fails and is reported; the others keep waiting and the pending count still shows them; nothing is retried by hand, and a queued request keeps its id across retries |
| App updated offline with a request queued by the older app | The request is counted as pending and holds back changes of existing debts until it finishes |
| Deleted while edited | Deletion wins; the editor is notified |
| Eaten and discarded at the same time (different values) | The first to reach the server wins; the later write is refused and its author notified |
| Eaten by two members (same value) | The first to reach the server wins. The second write is refused through the marker, its author sees "already marked as eaten", and the attribution stays with the winner. One chat message is left, posted by the winner (section 2.4) |
| The read that explains a refused item write fails or does not answer within 5 seconds | The generic message of that write is shown; the read is not retried |
| Item write from an app older than the attribution (no `lastEditedBy`, `lastEditedAt`) | Refused by the rules like any refusal: *rejected*, the generic message of that write, no retry. The app must be updated |
| Made personal while edited, or member removed while offline | Pending writes are refused when the connection returns |
| Refusal after the app was closed | Limit: the pending write is replayed and refused at the next launch, and the value silently reverts because no one is waiting for the result. The user sees the final server value, and its "Edited by" attribution in the edit dialog |
| Leave a household when the connection is lost during the action | The transaction fails or the 10 s bound ends it: `leave_household_failed`, the dialog can be dismissed, nothing is queued, so the user never leaves later without knowing. If the server committed after the bound, or only the reply was lost, the user may have left although a failure is shown; trying again is harmless. Limits: the cached fridge photos of that household are purged only when the leave is reported as done, so they stay on the device until the next sign-out |
| Offline right after leaving a household | A transaction does not update the local cache, which still lists the user as a member. `LeftHouseholdFilter` remembers the household that was left, and a lookup answered by the cache that returns it is treated as "no household", so the create/join screen is shown and the fridge is not reopened. A lookup answered by the server is never filtered, and joining or creating the household again forgets it. Limit: the memory lives in the process only; if the app is killed and restarted offline, the cache can show the household until the connection returns |
| Create a household when the connection is lost during the action | The transaction fails or the 10 s bound ends it: `household_generic_error`, nothing is queued, so the household is never created later without the user knowing. The outcome is then unknown (the server may have committed after the bound, or only the reply was lost), so the name and the type stay locked and the retry reuses the same operation id: it finds the household if it exists and never creates a second one. The wait is bounded, but the transaction itself is not cancelled: it can still commit after the bound. The household gate looks the membership up only at the start of the session and when onboarding is completed (the lookup goes to the server when online), so a household committed late is found at the next Continue after a retry, or at the next app start, not by itself while the user stays on the create screen. Limit: leaving the screen and starting again begins a new operation, so after an unknown outcome that did commit, the user can end up with two households |
| Create a household when the device is offline at the tap (connectivity changed after the button was enabled) | `HouseholdEntryGuard` refuses before the repository is called: `household_offline`. Nothing was sent, so if the attempt had just started its operation, the operation is dropped and the name and the type are editable again; an older operation, whose outcome is still unknown, stays locked |
| Join a household when the connection is lost during the action | The transaction fails or the 10 s bound ends it: `household_generic_error`, nothing is queued, so the user never joins later without knowing. If the server committed after the bound, or only the reply was lost (or the read of the household that follows the join failed), the user may have joined although a failure is shown; trying again is harmless (the member is added with an array union, so never listed twice). The same late-commit limit as for creating applies: the gate looks the membership up only at the start of the session and when onboarding is completed |
| Join a household when the device is offline at the tap | `HouseholdEntryGuard` refuses before the repository is called: `household_offline`, shown while the device is offline only. Nothing was sent |
| Photo upload fails or is offline | A photo step can be skipped; nothing is queued. An incident message needs its photo, so it is not sent and the user is told it needs a connection |
| Chat sender name out of date in the local cache | The rules refuse the message, because its `senderName` must equal the name in the server profile. The repository refreshes the sender's profile from the server in the background (`writeMessage`), so the next send uses the corrected name, and the user is told the message was not sent (`chat_send_error`); the app does not retry it |
| Sign-out with pending writes | The SDK keeps the writes of each account apart: they are not sent under another account, and are sent when the same account signs in again. The app never clears the cache |

## 7. Tests that prove the policy

Each line becomes at least one test, including boundary values. Conflict tests run against the Firebase emulator, with a second writer simulated as the other client. Firestore rules tests are instrumented tests (`androidTest`) that run against the same emulator.

- An edit writes only the changed fields, in one `update()`; untouched fields are never written.
- Different fields edited offline are both kept; same field: the last arrival wins.
- An edit refused by the server applies nothing and reverts all its fields.
- Quantity, edit form: the absolute value is written; boundary values 0, 1, 9999 and 10000 (0 and 10000 refused).
- Status: `ACTIVE` to `EATEN` and `ACTIVE` to `DISCARDED` are allowed, each with a `statusChangedAt` equal to the server time; `EATEN` to `DISCARDED`, `DISCARDED` to `EATEN`, a terminal status back to `ACTIVE`, and the same status written again with a new marker are refused; a status change without a marker is refused, and a repeated status without a marker is accepted because the rules cannot see it (the status stays the same and the attribution moves to that writer); a marker that is not the server time is refused; editing another field never changes the status or the marker.
- Status conflict: two clients write terminal statuses, different or the same; the first to arrive wins, and the other is refused, reverts to the winner's value and sees "already marked"; the attribution stays with the winner.
- Refusal reason: after a refused item write (edit, status change or sharing change) the app reads the item from the server; a missing item and a denied read each give their own message (deleted, no longer shared), a terminal status gives "already marked" for a status write, and a failed read, or one that has not answered after 5 seconds (boundary: 4.999 s is used, 5 s is too late), gives the generic message of that write without a retry. A refused creation reads nothing.
- Chat activity: it is posted only after a confirmed status write, so only the winner posts; its id does not depend on the sender, so an older app that repeats a status still leaves one message: the post is skipped when the message already exists; refused by the rules and not retried when both post at the same time; kept for a later attempt when the existence check fails for a transient reason.
- A write on a deleted item reports "deleted"; deleting twice is safe; an item is never recreated by an edit.
- An item made personal while another member edits it: the edit is refused and the item disappears from that member's list.
- A member removed while offline sees the write refused on reconnection.
- A write queued before a sign-out is not sent under another account, and is sent when the same account signs in again.
- `lastEditedBy` and `lastEditedAt`, on creation and on update: allowed with the caller's uid and the server time; each refused, on an otherwise valid write, with another member's uid, a client time (oldest, now, latest), a missing, null or wrongly typed field, and an edit that keeps the stored attribution; a status change needs `lastEditedAt` equal to the server time as well as the marker; the image-only update is allowed without the fields and refused when it changes another field; a deletion needs nothing; an item without the fields stays readable, an edit of it must add them, and its image can change without them; the attribution follows the last member who changed the item; a pending item shows an estimated time.
- A creation with an uncertain outcome is resolved by reading the document by id: a finished creation is never rewritten, `createdAt` never moves, and an author's edit or void before the check does not turn it into a rejection.
- Balances: derived, provisional while pending, invalid records ignored and flagged, voided records excluded, restored records included, expenses with stored `shares` still read.
- Empty unsynced ledger: a zero balance flagged *cached*, manual debts available, replaced by the synced ledger, and the zero kept if the server is lost again.
- Several manual debts offline: a second debt is accepted while the first waits (both kinds); a refusal of one does not hide the others or the pending count (banners shown together); a second change of the same debt is refused while the first is pending; a request queued by an older app holds changes back until it finishes, without blocking new debts, and other accounts and households are not affected.
- Unconfirmed manual debts: a creditor debt that is still pending stays out of the balance, comes back once confirmed or refused, and other pending writes stay provisional; the provisional flag goes when nothing else is pending.
- Two members recording different manual debts at the same time both keep their debt (Functions emulator test).
- Equal split: remainder distribution in user id order, identical to `PurchaseReview`, one participant, many participants, total of 1 cent.
- Chat: sending does not wait for the server, the pending indicator appears, the order is stable after sync. An end-to-end test (`OfflineChatE2ETest`) sends a message offline, reconnects and checks that the other member receives it exactly once.
- Chat sender name: a message whose `senderName` differs from the server profile is refused; the app refreshes the profile, reports that the message was not sent, and does not retry it.
- Settings: writes do not wait for the server; settings that cannot be read fall back to default values, through the single shared function, with its boundary values.
- Actions disabled in advance (create or join a household, leave a household, the personal photo of an item, sending an incident) are disabled with a message when offline and enabled when online; the household actions are also refused at the tap by `HouseholdEntryGuard` if connectivity changed after the button was enabled. The other blocked actions of section 3 report their failure after the attempt.
- Recipe previews (`RecipePreviewStoreTest`): only the title, image and retrieval time are stored; the batch survives a restart; it is cleared at sign-out, at an account or household change and when access is lost; corrupt or unapproved data is evicted instead of displayed.
- Connectivity: the banner follows the network state and `isFromCache`; one class decides.
- Cache: the configuration is applied before any Firestore use in the activity and in background workers.
- Firestore rules, allowed and refused cases: author id, timestamps, household membership, amount cap and positivity, author-only edit and void, forbidden field changes, status transitions, quantity range.

## 8. Decision records

### 8.1 Items

| Decision | Chosen | Why |
|---|---|---|
| Concurrent `EATEN` and `DISCARDED` | The first terminal state wins, enforced by the rules | Deterministic, works offline, and avoids two contradictory chat messages |
| Status write with the same value on a terminal item | Refused through a marker field `statusChangedAt`, written with `serverTimestamp()` by every status change and changeable only from `ACTIVE` | The rules compare the stored and the new document, so a repeated value is invisible to them; the marker makes it visible. It keeps the first writer's attribution, makes the first-wins rule literally true and means only the winner posts to the chat. It costs one field and one rule. The rule requires the marker on every status change; every app that sends the attribution already sends it, so nothing breaks. A repeated status without a marker stays invisible to the rules and changes only the attribution |
| Who changed an item last | `lastEditedBy` and `lastEditedAt` on every creation and update, checked by the rules against `request.auth.uid` and `request.time`; the image-only update is exempt; deletions and the Cloud Functions carry nothing | The author and the time cannot be forged, and the same fields serve the "Edited by" display. The image lookup is not an edit, so it must not take the credit. It is separate from `statusChangedAt`, which only refuses a repeated status |
| Rollout of the attribution rule | The app first, then the rules, deployed by the author | Both versions work with the old rules. After the deployment only apps that do not send the attribution yet are refused on item writes |
| Quantity 0 | Does not exist; the minimum is 1 | Eating or discarding removes the whole item, whatever its quantity |
| Edit with several fields | One atomic `update()` with the changed fields only | One write, one state, one message; no half-applied edit |
| Changing the sharing offline | Allowed | The owner is immutable, so the client can predict the outcome; blocking would break "fully usable offline" |
| Restoring an eaten or discarded item | Not supported | Keeps terminal states final and avoids new conflicts |
| Confirmation before eaten or discarded | Not required (accepted limit) | No undo exists, so a mistaken tap or swipe is final |
| Quantity | Edit form writes the absolute value; there are no +/- buttons | A form means "set to X"; the last arrival wins |
| Chat text and user settings offline | Queued, never awaited | Nothing in them needs the server |
| Incident messages offline | Not supported; online only | The photo goes to Storage, which has no offline queue, and the message is posted only once the photo is confirmed uploaded |

### 8.2 Expenses and settlements (F1)

Follow the [finance rollout runbook](finance-rollout.md) for deployment, the
cutoff, and callable retirement.

**Decision: direct client writes (F1).** Expenses and settlements are written by the client straight into Firestore, like items and chat. The SDK queues the write offline and replays it when the connection returns. The Cloud Functions `recordExpense` and `recordSettlement` stopped being the only writers and were removed from the code once nothing used them.

**Sequencing.** F1 was delivered after the item, chat, sync-status and cache work (phase 1). Before it, expenses and settlements were written online only through the Cloud Functions, and balances were already derived from the cache. The two functions stayed until every caller had moved, following the runbook above.

**Options considered:**

| Option | Description | Why not chosen |
|---|---|---|
| F1 (chosen) | Client writes directly; rules validate author, membership, amount and time; shares are computed on read | |
| F2 | Own local queue in front of the Cloud Function | Duplicates what the Firestore SDK already does (queue, replay, order); more code and more failure cases to test |
| F3 | Client writes a request, a Cloud Function validates and copies it into the ledger | Two collections and late rejections; its main benefit, the debt ceiling, cannot be applied fairly to concurrent offline writes |
| F4 | Finances online only, readable from the cache | Does not meet "fully usable offline"; was the interim state before phase 2, which is now delivered |

**What F1 gives up, on purpose:**

- The debt ceiling on settlements. It needs a read of the whole ledger in one transaction, which offline clients cannot do. Overpaying flips the balance; the payer can void the record, and the UI warns first.
- The server-side check that shares sum to the total. Replaced by construction: only the total and the participants are stored, and one shared function computes the equal split.
- The atomic update of a stored balance. Balances are not stored, they are derived from the ledger.

**What the rules still enforce (section 5):** direct expense `authorId == paidBy == request.auth.uid`, no client writes to `manual-debt-` IDs, household membership of the author and participants, positive and capped amounts, non-empty participants, timestamps against `request.time`, and direct edit and void by the author and payer only.

**Residual risk:** a household member can still declare a false expense in their own name. This is the same trust level as before; the record is a declaration, not a proof of payment.

**Manual debts.** A debt recorded by its debtor has the creditor as `paidBy`, so the author of the write is not the payer and F1 cannot accept it.

- **Debtor:** `recordManualDebt` records a debt the caller owes, and `changeManualDebt` corrects or deletes it. Both remain available after the legacy callables are retired and use the legacy `shares` shape, which the current balance reader supports. The correction callable checks for later legacy and direct settlements before it edits or deletes a debt.
- **Creditor:** the current app writes new creditor debts with an ordinary expense ID, the writer as payer and author, and the debtors as participants. The creditor can edit or void them through the ordinary expense controls, including offline. Debts recorded before creditors wrote directly retain their `manual-debt-` IDs and are changed through `changeManualDebt`.
- **Rules:** an expense whose id starts with `manual-debt-` is written only by the functions. Clients can read it, and the rules refuse any client create, update or void of it. Without this, its `paidBy` (the creditor) could edit a debt that the debtor recorded. The rule check is the id prefix, so no new field is needed.
- **What it costs:** a debt the debtor records or changes offline stays queued on the device, out of the balances, until the connection returns and the function confirms it. If the function refuses it (for example a later payment locks the debt), the debtor only learns it then.
- **Who may change a `manual-debt-` debt:** only the account that recorded it, creditor or debtor. `changeManualDebt` accepts the caller when they are the creditor or the single debtor of the debt and hold its submission marker (`users/{uid}/expenseSubmissions/{id}`, created in the same commit as the debt), and a correction cannot move them to the other side. Balances shows Edit and Delete only for those debts (`isManualDebtChangeableBy` and the user's submitted ids). A request without `submitterId`, from an app that predates creditors writing directly, is accepted only from the debtor. The rules above need nothing more, since they refuse all client writes to `manual-debt-` ids.

| Option | Why not chosen |
|---|---|
| Add an author field distinct from `paidBy` | Changes the expense shape and the ledger rules before they are deployed, for one flow |
| Only the creditor records a debt | Removes the debtor flow and its corrections, both already delivered |

## 9. Known gaps (to align with this policy)

**Finance rollout**

- The current code writes settlements and creditor-recorded debts directly, and new shared receipt expenses through a batch that needs the server (section 2.6). It supports settlement void and restore and warns before an overpayment. The legacy receipt recovery callable preserves eligible pre-upgrade purchases.
- `recordExpense` and `recordSettlement` are no longer exported by the Cloud Functions, and the task that tracked their retirement is closed. The production cutoff, the user notice and the deletion verification follow the [finance rollout runbook](finance-rollout.md) and are recorded in the issue of that rollout; this document does not claim them. Once the two callables are deleted in production, an older app that still calls them gets `NOT_FOUND` and keeps retrying (runbook, step 5). `recordManualDebt`, `changeManualDebt`, `correctReceipt` and the legacy receipt recovery callable stay deployed.

**Sync status and blocked actions**

- A write made while online on a document that no listener observes does not show the syncing banner while it is pending (for example the push token); it is seen only if it is queued at launch or at a reconnection. The write is not lost; only the banner does not mention it, and it shows only on a slow connection that the system still calls validated. The follow-up that would have fixed it was closed as not planned; it can be reopened if a real case appears.
- The state *rejected* has no common display: a refused write is reported by a generic message of its own feature (for example `fridge_status_failed`).
- The actions of section 3 were checked by hand in airplane mode in the audit of the actions blocked offline, but the audit is not finished. What it observed is an error shown after the attempt for the pseudo and the profile photo, which was accepted by decision. The message of the barcode lookup in section 3 is read from the code: the audit did not record it. The task that disables these actions in advance is still open. The shared `SyncStatusMonitor` state is available to disable more actions.
