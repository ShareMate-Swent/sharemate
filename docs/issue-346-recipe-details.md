<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Recipe details and instructions (#346)

## Scope and architecture

The details UI targets `main` after #576 merged (`df3fe213`). It uses the
existing suggestions ordering, sorting and expiry behavior. #577 provides the
card action, destination and presentation. #347 extends error recovery.

`RecipeCard` → Navigation → entry-owned `RecipeDetailViewModel` →
household-bound `RecipeDetailRepository` → Firebase `getRecipeDetails` →
saved suggestion in Firestore, then Gemini when the details are missing → validated
domain model → Compose. MainActivity wires the real Firebase adapter. The details
interface has no suggestions or inventory write API.

## Provider contract and security

`getRecipeDetails` reads the suggestion saved by `suggestRecipes`. When complete details
are missing, it sends the stored title and ingredient names to Gemini, which returns an
amount and a unit for each ingredient and the ordered preparation steps. The backend
validates them as untrusted data and stores complete details in the recipe document, so
later openings read them without a new generation. Details are never prefetched. The ID is
a positive decimal string of at most 16 digits that fits an exact JSON integer. A recipe
that is not stored returns `not_found`. A generated recipe has no image and no source URL.

Firebase authentication and household membership are checked before any provider call. The
`europe-west6` callable uses the server-side `GEMINI_API_KEY` secret and exposes no
credential in the model, URL, payload or diagnostics. `recipe-detail-budget.js:DETAIL_POLICY`
reserves 20 generations per UID/UTC day, 2 seconds between attempts per UID and 60 per
project/UTC day. Both counters are reserved atomically in Firestore, with safe Number and
BigInt reads and no client access to `recipeDetailBudgets`. Rejections before reservation do
not consume allowance. Attempts sent to the provider count even on failure. Suggestions keep
10 requests/day/UID and a 30-second cooldown. A provider 402/429 maps to quota. What leaves
ShareMate is described in `recipes/gemini-privacy.md`.

## Presentation and recovery

Validated HTTPS images and source URLs are optional. URLs with embedded
credentials are rejected. Source activation launches the browser and shows
feedback if a handler is missing or blocked. Android renders plain text from
provider HTML and preserves the order and numbering of available steps.
When no usable structured step remains, it displays fallback instructions or
an unavailable message. Missing quantities, units and ingredient lists remain
explicit. Amounts use the display locale and preserve tiny positive values.
Bounds are 250 ingredients, 250 steps, 10,000 characters per text and a 512 KiB provider
body. Dropped or truncated optional data is marked partial.

The screen presents loading, authentication, access, invalid ID, not found,
offline, service, timeout, quota, configuration and malformed states. Retryable
failures only retry the current detail. This UI displays the offline failure
reported by the repository. The #347 recovery stack adds immediate offline
feedback when connectivity is known and allows explicit retry after reconnection.

## Navigation and verification

Each card exposes one labelled action and passes only the stable provider ID.
The detail destination and its user/household-scoped ViewModel survive rotation;
leaving or switching sessions cancels obsolete work. Back preserves the list,
selection and scroll without requesting more suggestions. Details are held in
memory for the destination, and detail images disable disk-cache reads/writes.

| Scenario | Automated evidence |
| --- | --- |
| Fridge → suggestions → detail → back | Navigation tests for single activation, rotation, list restoration and no refetch |
| Invalid ID and obsolete work | Navigation tests for rejected routes, sign-out, household switch and detail retry cancellation |
| Quantities, partial content and instructions | Compose tests for tiny quantities, large fonts, ordered steps and plain-text fallback |
| Source URLs and failures | Browser security/missing-handler tests, HTTPS validation and visible feedback |
| Auth, membership and quotas | Core adapter and callable tests from #576, including Auth/Firestore integration |

For manual verification, use an authenticated household with fridge items. Open
a real suggestion and inspect available quantities, preparation and partial-data
messages. Rotate during loading, then go back and check
that sorting and scroll are preserved. To verify recovery with #347 integrated,
disconnect before opening a recipe and reconnect before explicitly retrying.

If the target environment needs the detail callable, the targeted deployment is:

```sh
npx firebase-tools@15.37.0 deploy --project sharemate-swent --only functions:getRecipeDetails
```
