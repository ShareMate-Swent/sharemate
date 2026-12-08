<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Recipe details and instructions (#346)

## Scope and architecture

The details UI targets `main` after #576 merged (`df3fe213`). It uses the
existing suggestions ordering, sorting and expiry behavior. #577 provides the
card action, destination and presentation. #347 extends error recovery.

`RecipeCard` → Navigation → entry-owned `RecipeDetailViewModel` →
household-bound `RecipeDetailRepository` → Firebase `getRecipeDetails` →
Spoonacular → validated domain model → Compose. MainActivity wires the real
Firebase adapter. The details interface has no suggestions or inventory write API.

## Provider contract and security

[Recipe information](https://spoonacular.com/food-api/docs#Get-Recipe-Information)
supplies the title, image, ingredients, ordered analyzed steps, fallback
instructions and source URL in one on-demand request. Details are never
prefetched. The positive decimal ID must fit an exact JSON integer (at most
9,007,199,254,740,991). The returned ID must match, and the title is required.
Nutrition, wine pairing and taste add-ons are disabled.

Firebase authentication and household membership are checked before HTTP. The
`europe-west6` callable uses the server-side Secret Manager binding, rejects
redirects and exposes no credential in the model, URL, payload or diagnostics.
`recipe-detail-budget.js:DETAIL_POLICY` reserves 20 attempts per UID/UTC day,
2 seconds between attempts per UID and 60 attempts per project/UTC day.
Both counters are reserved atomically in Firestore, with safe Number and BigInt
reads and no client access to `recipeDetailBudgets`. Rejections before reservation
do not consume allowance. Attempts sent to the provider count even on failure.

Details cost 1 point each. Suggestions retain 10 requests/day/UID and their
30-second cooldown. A ten-result search costs 1.1 points. Up to 60 detail points
plus 11 suggestion points per active UID/day can exceed the shared provider
allowance, including any use by other services. Provider 402/429 maps to quota.

## Presentation and recovery

Validated HTTPS images and source URLs are optional. URLs with embedded
credentials are rejected. Source activation launches the browser and shows
feedback if a handler is missing or blocked. Android renders plain text from
provider HTML and preserves the order and numbering of available steps.
When no usable structured step remains, it displays fallback instructions or
an unavailable message. Missing quantities, units and ingredient lists remain
explicit. Amounts use the display locale and preserve tiny positive values.
Provider bounds include 250 ingredients, 50 sections, 250 total steps and a
1,000,000-character body. Dropped or truncated optional data is marked partial.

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
a real suggestion and inspect available quantities, preparation, partial-data
messages and the source action. Rotate during loading, then go back and check
that sorting and scroll are preserved. To verify recovery with #347 integrated,
disconnect before opening a recipe and reconnect before explicitly retrying.

If the target environment needs the detail callable, the targeted deployment is:

```sh
npx firebase-tools@15.37.0 deploy --project sharemate-swent --only functions:getRecipeDetails
```
