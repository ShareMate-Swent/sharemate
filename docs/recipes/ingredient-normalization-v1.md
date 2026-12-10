<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Ingredient normalization V1

This contract extends the existing `suggestRecipes` callable. Spoonacular supplies the
recipes, counts, IDs, images and details. The Groq spelling fallback was removed in
[#774](https://github.com/ShareMate-Swent/sharemate/issues/774): Gemini
([#771](https://github.com/ShareMate-Swent/sharemate/issues/771)) reads raw names, and its
data flow is described in the [Gemini privacy note](gemini-privacy.md). The Android
snapshot remains the source of stock identity and freshness. No new callable, paid fallback, inventory writes or offline data fields.

## Batch contract

`normalizeBatch(items, {signal}) -> Promise<Decision[]>` takes
`[{index, name}]` for 1–50 submitted ingredient names. `index` is the zero-based
position in the original `ingredients` request array, never a stock, household or
provider ID. A full batch is contiguous and unique. A subset sent to a resolver retains
its sparse original indexes. `name` is the submitted string, bounded by the existing
80 UTF-16 code unit limit and treated as data. Blank names and control characters
still return `invalid-argument` before reservations or provider calls. A comma is
valid in the submitted name, but unsafe as one term in Spoonacular's comma-joined
query. The callable omits only that indexed item from normalization and search.
Cancellation aborts work and propagates to the caller. An optional provider timeout
leaves unresolved items unchanged.

Return exactly one decision per supplied index in input order:

- `{index, status: "resolved", ingredientKey, searchName}` identifies a lexicon entry.
  `ingredientKey` is a stable, language-independent lowercase ASCII slug for a specific
  food and meaningful form. `searchName` is its reviewed English Spoonacular query term,
  taken from the lexicon, with no commas or control characters. Never use model text as
  a search term.
- `{index, status: "ambiguous"}` means multiple plausible foods or insufficient evidence
  for a particular candidate. `{index, status: "unknown"}` means no viable candidate.
  Both retain the submitted query-safe name for the query and establish no new ingredient equivalence.

The deterministic resolver accepts exact normalized aliases, then evaluates bounded edit
distance over whole names including multiword entries. An automatic correction requires a
small distance, a clear lead over other distinct food keys and preservation of meaningful
qualifiers. Exact aliases that conflict are ambiguous. Tune thresholds against held-out
typos kept separately from the shared acceptance fixtures. The shared text batches
run with `proposer: null`. In the ambiguity case, bare cream maps to two fixture
candidates (light and heavy cream), with no generic cream key in that fixture.
Keep green onion distinct from onion, whole milk from skim milk, and apple from
applesauce. Recheck the name bounds and forbidden characters after canonical lookup.

## Optional proposer

`createIngredientNormalizer({proposer})` still accepts an optional
`propose(items, {signal})` function for the `proposerCases` fixtures. Production passes no
proposer, so only the deterministic resolver runs.

## Callable compatibility and expiry matching

Keep the existing request shape and household authorization. After validating the
request, P4 filters out names containing an ASCII comma **before** invoking the
normalizer or reserving quota. Pass the remaining names with their original,
possibly sparse indexes. Do not split, clean, renumber or write back excluded names.
If none remain, return `{recipes: []}` after authorization, without a
Spoonacular reservation or provider call.

Build one Spoonacular query from resolved search names and unresolved originals
among the remaining items. Deduplicate query strings while keeping every eligible
original index. Even if normalization fails, the raw-query fallback uses only the
filtered items. Keep the provider's counts and the existing result cap. The
`queryCases` fixtures specify the normalizer input, query terms and eligible indexes.
An empty query has no reservations and no provider calls.

An enhanced recipe may contain `matchedIngredientIndexesV1`, an ascending array of
unique indexes into the **original request**. Build it only from valid structured
`usedIngredients` evidence. Resolve provider names using deterministic exact lexicon
aliases, then join with the accepted food keys. Exact normalized original-name matches
remain valid for unresolved names. Never match by title, counts or substring. A
canonical match expands to every corresponding eligible original index. An excluded
index never appears in enhanced metadata. If usage metadata is
malformed (wrong list type, count mismatch or any invalid entry), omit
`usedIngredients` for the entire card, keep the recipe and log a fixed reason without
provider text. The enhanced response emits `[]`: the discarded usage is also invalid
for legacy matching. Legacy clients therefore receive no usable usage for that card.

- **Present and valid**, including `[]` — authoritative for this recipe. An empty array
  confirms no usable match. For malformed usage on the enhanced path, emit `[]`.
- **Absent** — legacy response. Use the existing conservative name match if the legacy
  usage is valid. No usable legacy metadata means no expiry priority.
- **Present but invalid** — ignore the complete array and use the same legacy fallback.
  Reject out-of-range indexes, duplicates, unsorted arrays and invalid types.

Android maps indexes back to its immutable request snapshot, including all visible
stock rows sharing that query name. A recipe gains priority when a matched available
stock is `EXPIRED` or `EXPIRES_SOON`, following [#345](https://github.com/ShareMate-Swent/sharemate/issues/345).
Unknown dates, stock outside the expiry window and discarded stock confer no priority.
The legacy path uses the same stock statuses and exact normalized names from valid
`usedIngredients`. The recipe fixtures encode both the wire behavior and the expected
`prioritizedIndexes` over `recipeSnapshot`. These are the sorted, distinct request
indexes having at least one qualifying stock. Preserve original names, identities and
expiry status, the default order, stable ties, title sorts, cancellation and no writes.

## Parallel implementation ownership

| PR | Owns | Interface and acceptance |
| --- | --- | --- |
| P1 | `functions/ingredient-normalizer.js`, sibling lexicon and unit tests | Export `normalizeBatch(items, {signal})` on a normalizer with an injected optional proposer. Export `exactIngredientKey(name)` for provider metadata. Pass the text fixtures, reject qualifier changes and never require a typo to be an exact alias. |
| P3 | Android recipe index decoder, `FirebaseRecipeRepository.kt` and repository tests | Decode `matchedIngredientIndexesV1(value, submittedCount)` as a validated index list or null. Test duplicate stocks, empty versus absent, invalid indexes, legacy behavior and no extra calls or writes. |
| P4 | `functions/index.js`, `functions/recipes.js` and callable tests | Compose P1, emit indexed metadata and test one Spoonacular call, auth and quota preservation, mixed-name filtering, an all-excluded result without reservations, malformed usage isolation. Assert the schema index maximum and name length match the callable input constants. |

P1 and P3 can start from this contract independently with test doubles. P4
integrates their outputs after the existing expiry and recovery repository changes
are stable (#592 and #579). Keep each PR below 1,000 changed lines including tests.

The schemas validate shape. JSON Schema `maxLength` counts Unicode code points.
Check JavaScript UTF-16 length, blank names, index alignment/uniqueness, sortedness
and request-dependent bounds in code.
