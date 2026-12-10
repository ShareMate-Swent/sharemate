<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Financial services

Run the backend tests from the repository root with Node.js 22 and Firebase CLI installed.

```sh
npm --prefix functions install
firebase emulators:exec --only auth,firestore,storage,functions --project demo-sharemate "npm --prefix functions test"
```

The app writes new expenses and settlements directly to Firestore. The callable functions in
`europe-west6` still handle debtor-recorded manual debts, corrections to existing manual debts,
and eligible pre-upgrade receipt charges. Retrying a callable uses the original operation ID
and payload. See the [finance rollout runbook](../docs/finance-rollout.md) for deployment and recovery.

Run the expense unit tests independently with `node --test functions/expenses.unit.test.js`
from the repository root. The full test command above also runs callable and Firestore emulator tests.

The household join batch now submits the invite code with the private profile link.
Deploy the rules in coordination with the Android update. An older client cannot add a
new membership under the tightened rules because its join batch omits this field.

`cleanupDeletedHouseholdReceipts` runs only after a household document is deleted. It removes
the household's `receiptBackups`, legacy `receipts`, and `receiptPhotos/{householdId}/` files.
Leaving a shared household does not trigger this function and keeps its history available to
the remaining members. Cleanup is asynchronous and retries on failure; membership rules revoke
access immediately. Deploy the new function alongside the Android update. This change does not
alter whether the household feature permits leaving a private household.

The Android client clears its receipt cache and photos after a successful departure. Before
leaving a shared household it finishes uploading its own retained receipts; an upload failure
keeps membership and local history intact. Server membership snapshots also reconcile local
caches after a departure or deletion on another device. Offline snapshots never trigger eviction.
Rejoining downloads the household history again through the existing receipt synchronization.

Receipt backups are scoped by their immutable creator at
`users/{ownerId}/receiptBackups/{receiptId}`. Deploy `firestore.indexes.json` with the rules and
updated clients; household history uses a `receiptBackups` collection-group query. Existing
preview backups at the old top-level path must be migrated by a trusted administrator before
switching clients; never accept a caller-supplied owner as a migration authority.

Corrections send `originalTitle` alongside the original rows and expense. The server compares
all three before applying a new correction. The original title must be retained in the local
correction journal so retries preserve the same request identity. Older clients that omit it
must refresh/update rather than overwrite a newer title.

## Private household deletion

`deletePrivateHousehold` in the same region deletes a private household with everything in it: its
items and their photos, its receipts, the creator's receipt backups and deletion markers for it,
its sub-collections, incident and receipt photos, and finally the household document together with
the link on the creator's profile. Only the creator can call it, only for a private household with
no other member, so a shared household is never deleted this way. Clients cannot delete a household
directly; the Firestore rules deny it. The request is exactly `{ householdId }`.

The household document goes last, so a failed call leaves the household in place and calling again
only redoes what is left. The cleaning repeats until a pass finds nothing, so an item added from
another device meanwhile is removed too, and a household that keeps receiving writes is kept and the
call fails, to be repeated. Every deletion checks, in the same transaction, that the household is
still the instance that was authorized (same `createTime`). If it was deleted or created again under
the same ID, the cleaning stops and the new household is not touched. The final transaction does the
same check.

Once the household is gone, a last sweep removes what the caller wrote meanwhile (for example a
receipt saved from another device after the last pass): their items, receipts, receipt backups and
deletion markers, and their photos in the household folders. The rules refuse to create any once the
household is gone, so one pass is enough. Only the caller's own data is swept, which keeps it safe
when the household was already gone, so a retry runs it again. This makes a leftover very unlikely
but cannot rule it out; for example, a write that lands in the same instant as the final transaction
can still survive. A household that is already gone counts as deleted. The function runs for up to
300 seconds, so callers should wait longer than that.

The function and its Storage access need deployment. Its tests run in two ways: the unit tests need
no emulator, and `private-household.test.js` calls the function against the Auth, Firestore, Storage
and Functions emulators.

```sh
node --test functions/private-household.unit.test.js
firebase emulators:exec --only auth,firestore,storage,functions --project demo-sharemate-ci \
  "node --test functions/private-household.test.js"
```

## Recipe service (#338)

`suggestRecipes` is an authenticated v2 callable in `europe-west6`. It checks current
household membership and accepts only `{ householdId, ingredients, resultLimit? }`: 1–50
names, each at most 80 characters, and an optional `resultLimit` from 1 to 15. Without
`resultLimit` the callable returns at most 10 recipes, the limit installed builds accept;
current Android builds send 15. Android reuses `RecipeIngredientProvider`; empty stock
returns an empty list locally. Availability and expiry rules are not duplicated.

Since #771 the callable asks Gemini (`gemini-3.5-flash-lite`, pinned because
`gemini-2.5-flash` was retired on 1 December 2026; one `generateContent` call with
`responseJsonSchema` and `thinkingLevel: "minimal"`) for at most `resultLimit` recipes, with a 22-second provider timeout inside the
30-second function timeout. Ingredient names are sent only as JSON data `[{ index, name }]`,
and recipe titles and ingredient names are requested in English. The model marks each recipe
ingredient with the index of an owned ingredient or `null`; the server range-checks those
indexes and computes `matchingIngredientCount`, `missingIngredientCount`,
`missingIngredients`, `usedIngredients` and `matchedIngredientIndexesV1` itself (model counts
are never trusted), then sorts by fewest missing ingredients (stable on ties). Any malformed,
truncated or blocked model output rejects the whole response as `data-loss`, and so does a body
over 1,000,000 UTF-8 bytes: it is read as a stream and reading stops once the limit is passed.
The response shape is unchanged: `{ recipes: [{ id, title, imageUrl, matchingIngredientCount,
missingIngredientCount, missingIngredients, usedIngredients, matchedIngredientIndexesV1 }] }`;
`imageUrl` is always null. Raw provider text, ingredient names and credentials are never
returned or logged. Quota errors (HTTP 402/429) use `resource-exhausted`, provider timeout
uses `deadline-exceeded`, and other provider failures use safe `internal` errors.
Android maps transport unavailability to `Offline`, other failures to `ServiceError`,
and always preserves coroutine cancellation. Cancellation does not guarantee that an
already executing backend request stops or avoids consuming provider quota.

Each returned recipe is stored, in one transaction before the response, in
`households/{householdId}/generatedRecipes/{id}` with `title`, `ingredients: [{ name }]`,
`createdAt` (server timestamp) and `createdBy` (the authenticated UID). Household members
can read these documents; only the Admin SDK writes them. The 16-digit `id` is random and
can never be a real Spoonacular id. **Known gap until #772:** `getRecipeDetails` still asks
Spoonacular, so opening a generated recipe shows "Recipe unavailable" (or a service error)
and spends one detail-budget point; #771 and #772 should ship in the same deploy.

Deployment requires an authorized maintainer to create the secret with
`firebase functions:secrets:set GEMINI_API_KEY` and deploy `suggestRecipes`.
`SPOONACULAR_API_KEY` remains bound only to `getRecipeDetails`. This change does not
configure any real secret or deploy anything. Never put a key in Android resources,
BuildConfig, source control, test fixtures or CI. Missing configuration fails safely before
any quota is reserved. Server-side per-UID limits are described below.

Deterministic tests need no Gemini account or real key:

```sh
node --test functions/recipes.unit.test.js
# With local Auth and Firestore emulators (demo project only):
node --test functions/recipes.test.js
```

The unit tests inject HTTP transport. The integration test verifies emulator-issued
identity tokens and current Firestore membership against the service handler, using
injected HTTP responses; it does not invoke a deployed function or Secret Manager.
The empty-fridge Android navigation regression also needs no provider key.

AI assistance: OpenAI Codex generated the service adapter, callable, tests and this
section. Automated results are recorded in the delivery report; no personal human
verification or manual emulator test is asserted here.

### Server-side recipe request limits

Before calling the recipe provider, the service reserves usage atomically in Firestore:

- Maximum 10 accepted requests per Firebase Auth UID per UTC calendar day.
- At least 30 seconds between accepted requests, including across midnight.
- The UID comes from callable authentication, never from request data; changing
  household or ingredients does not reset the budget. Different UIDs are independent.
- Each transaction retry re-reads the trusted server clock. A new UTC day resets the
  count, but preserves the previous timestamp for the cooldown; clock rollback cannot
  reopen a previous allowance.
- Authentication, input validation, membership and service-key configuration are
  checked before reservation. Exceeding a limit returns a safe `resource-exhausted`.
  A failed/corrupt Firestore reservation returns a safe `internal` and never invokes
  the provider. Provider failures and timeouts do not refund a committed reservation.

`recipeRequestBudgets/{sha256(uid)}` stores only the UTC day, accepted count and last
accepted server time in milliseconds. The existing Firestore rules grant no client
access to this root collection. Emulator tests assert that owners, other users and
unauthenticated clients cannot read, list, create, update or delete these records.
Only the Admin SDK writes them. Stored integer counters/timestamps support both
Number and BigInt reads, matching the production `useBigInt: true` setting. Only
exact safe integers are normalized; strings, unsafe values and invalid budgets
still fail closed. Existing budget documents require no reset or migration.
The emulator suite uses the production read mode and verifies repeat requests,
concurrent/daily boundaries, UTC rollover and retained charges on provider failure.
The limits do not alter the `suggestRecipes` request
or success-response contract. Clients before #347 use their existing generic error
fallback. The versioned reason and timing metadata is available to the Android clients
introduced by #578 and #579.

Tests require no real API key. Run all `*.unit.test.js` files for policy and failure
cases, and `recipe-rate-limit.test.js` with local Auth/Firestore emulators for real
transaction contention, UTC rollover, UID isolation and client-rule enforcement.
Per-UID protection does not impose an overall project budget across multiple accounts.

### Recipe ordering and missing-name contract

Android stably sorts by `missingIngredientCount` ascending (zero first). The callable
forwards valid `missedIngredients[].name` as `missingIngredients` in provider order;
it does not recompute matches or rank recipes. Older responses without this field remain
readable as count-only. The updated callable must be deployed for cards to display real
missing-ingredient names; names are never inferred from counts.

The provider request explicitly uses `ranking=2` (minimize missing ingredients), as documented
at https://spoonacular.com/food-api/docs#search-recipes-by-ingredients. This selects a result
pool consistent with full matches first; it is still a bounded ten-result search, not an
exhaustive guarantee that every possible complete match will be returned. Partial matches
can still be returned: ranking is not a full-match filter. Android applies
`fullMatchesFirst` from `RecipeOrdering.kt` once per response; ties preserve repository order, with no extra matched
count or title tie-breaker.

Malformed cosmetic missing-name metadata degrades only the affected recipe to count-only.
The backend omits `missingIngredients` for that row, rather than sending an inconsistent
empty array with a positive count. Android independently applies the same fallback to
malformed present lists; absent legacy fields remain count-only without a diagnostic.
Non-list, count mismatch, non-string, blank and over-length entries emit only the validated
recipe ID and a fixed reason (`not-list`, `count-mismatch`, or `invalid-name`). Diagnostic
callbacks are injectable; no provider text, ingredient names or credentials are logged.
Invalid counts, IDs, titles and images still reject the complete response. Valid names
are trimmed before validation and accept up to 200 useful characters. Sorting always uses the unchanged validated count.

All missing names remain readable: no arbitrary ingredient-count limit or UI ellipsis is
introduced, because #343 requires listing what is missing. Spoonacular does not document a
per-recipe missing-name maximum in this endpoint. The existing one-million-character response bound,
ten-recipe limit and per-name length validation remain; very large cards can require scrolling.
The separator is localized, and a Compose regression covers a long list with double font size.

### Expiring food priority (#345)

Spoonacular findByIngredients documents `usedIngredients[].name`:
https://spoonacular.com/food-api/docs#search-recipes-by-ingredients
The callable optionally returns `usedIngredients: [{ name }]`, validating names and their
count against `matchingIngredientCount`. No IDs, quantities, originalName aliases or raw
provider fields are forwarded. Missing usage remains unknown for legacy compatibility;
malformed present usage is omitted for that recipe, with a fixed diagnostic reason.
Android handles malformed usage on the same per-card basis.

Android obtains names and expiry from one request-time RecipeIngredientExpiryProvider
snapshot, reusing preferences/defaults and ExpirationDates.status(). It compares structured
used names with available EXPIRED or EXPIRES_SOON stocks using exact normalized names
(NFKC, whitespace, trim and Locale.ROOT). Distinct plurals and qualified names remain
unmatched unless they are equal after this normalization. Broader normalization is tracked
in [#598](https://github.com/ShareMate-Swent/sharemate/issues/598). A duplicate stock name
qualifies if any of its available stocks is expired or expires soon.

Enabling the option stably puts qualifying recipes first and preserves #343's default
ordering within both groups. The expiry day counts as expired. Unknown dates and missing
or invalid usage do not confer priority. Active expired food remains eligible for the same
suggestion request with or without the option; discarding an item removes it from both the
request and priority. Stock status is not a food-safety assessment. No new provider request
occurs on selection or clear. Freshness comes from the last explicit request.

Deploy the extended callable to obtain real usage data. Old responses remain readable and
cannot receive expiry priority. No real key or deployment is needed by deterministic tests.

### Recipe details (#346)

`getRecipeDetails` uses the real Spoonacular information endpoint, the existing
server-side secret and a separate author-approved quota: 20 attempts/UID/UTC day,
2-second cooldown, 60 attempts/project/UTC day. Both counters are reserved atomically;
existing suggestion limits are unchanged. Optional provider data is mapped without
inventing quantities or preparation steps. No persistent cache or deployment is
included. See [the contract, security, quota and verification map](../docs/issue-346-recipe-details.md).

### Recipe recovery and partial offline previews (#347)

Recipe callables now return safe version-1 reason/timing metadata alongside standard
Firebase codes. Policies, atomic reservations and the BigInt correction are unchanged.
Only known application reset/cooldown information is returned; provider reset stays
unknown. The preview store accepts only IDs, titles, image URLs and retrieval time.
The list and navigation integration follows in #579 and #580. See [recipe recovery work (#347)](https://github.com/ShareMate-Swent/sharemate/issues/347).
No deployment is included.
