<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Ingredient normalization V1

This contract extends the existing `suggestRecipes` callable. Spoonacular supplies the
recipes, counts, IDs, images and details. Groq Free is an optional spelling and language
fallback, disabled by default. The Android snapshot remains the source of stock identity
and freshness. No new callable, paid fallback, inventory writes or offline data fields.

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

## Optional Groq boundary

`propose(items, {signal}) -> Promise<Proposal[]>` receives at most eight unresolved
items as `{index, name, candidateKeys}`, with at most five eligible lexicon keys per item.
It returns `{index, ingredientKey}` for every supplied index, with null for abstention.
The [contract schema](ingredient-normalization-v1.schema.json) defines these input
rows and the strict object wrapping the proposals. The adapter unwraps it. Reject a malformed,
incomplete or duplicate-index batch, or a proposal outside its row's candidates.
The deterministic validator checks evidence and meaningful qualifiers before accepting
any proposal. It may accept a novel typo with sufficient evidence. A model choice
alone cannot break an unresolved food ambiguity. Names without eligible candidates
remain unknown. No provider prompts or responses are persisted or logged by ShareMate.

Use a fixed Groq Free model (`openai/gpt-oss-20b`), a backend-only key and no tools,
retry or paid fallback. Supply only bounded names, indexes and candidate identifiers.
Keep the option off by default and skip it without an enabled Free configuration.
Use one optional attempt per suggestion, capped at 2 s for the optional path,
including at most 1.5 s for HTTP, within the existing 15 s callable budget.
Preserve the Spoonacular timeout of up to 8 s and skip Groq if the time remaining
cannot accommodate both deadlines. Honor caller cancellation even during fallback.

`reserveNormalizationAttempt(db, uid, nowMillis) -> Promise<boolean>` grants a slot
atomically across user and project counters. Initial limits are 2 attempts per UID
per UTC day, 15 per project per UTC day and a global 30 s cooldown spanning midnight.
The shared project counter can contend under concurrency. Keep both counter documents
backend-only (deny all client reads and writes, as for the existing suggestion
budget). Reuse `storedInteger` from `functions/stored-integer.js` when reading counters.
Reserve immediately before dispatch and count failed dispatched attempts. A late reservation must not dispatch after
the deadline. Keep any reservation already committed to avoid unsafe refunds. A budget refusal,
storage failure, missing key, bad response, timeout or 429 skips the optional
corrections. The Groq gate does not replace the existing Spoonacular reservations.
Free inference does not guarantee zero incremental Firebase costs. Production
activation requires cost and privacy review, user-facing disclosure and verification
of Zero Data Retention for the chosen project and endpoint. Groq documents limited
reliability/abuse logging of inputs and outputs for up to 30 days, subject to legal
retention requirements, and says it does not train models for its own purposes on
customer data. See [Groq data controls](https://console.groq.com/docs/your-data) and
[Groq Trust Center](https://trust.groq.com/faq). The two attempts cap eligible fallback
requests, not ingredients or successful corrections. Actual benefit depends on
unresolved names, candidates, other users' traffic and provider availability.

## Callable compatibility and expiry matching

Keep the existing request shape and household authorization. After validating the
request, P4 filters out names containing an ASCII comma **before** invoking the
normalizer or reserving quota. Pass the remaining names with their original,
possibly sparse indexes. Do not split, clean, renumber or write back excluded names.
If none remain, return `{recipes: []}` after authorization, without a Groq or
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
| P2 | `functions/ingredient-groq.js`, `functions/ingredient-normalization-budget.js`, their tests and any counter-only rules | Export `createGroqProposer({key, transport})` returning `propose`, and `reserveNormalizationAttempt(db, uid, nowMillis)`. Test schema, timeouts, disabled mode, malformed and rejected proposals, atomic concurrency, cooldown, UTC reset and denied client reads/writes. |
| P3 | Android recipe index decoder, `FirebaseRecipeRepository.kt` and repository tests | Decode `matchedIngredientIndexesV1(value, submittedCount)` as a validated index list or null. Test duplicate stocks, empty versus absent, invalid indexes, legacy behavior and no extra calls or writes. |
| P4 | `functions/index.js`, `functions/recipes.js` and callable tests | Compose P1 and gated P2, emit indexed metadata and test one Spoonacular call, auth and quota preservation, mixed-name filtering, an all-excluded result without reservations, malformed usage isolation and fallback with Groq simulated. Assert the schema index maximum and name length match the callable input constants. |

P1, P2 and P3 can start from this contract independently with test doubles. P4
integrates their outputs after the existing expiry and recovery repository changes
are stable (#592 and #579). Keep each PR below 1,000 changed lines including tests.

The schemas validate shape. JSON Schema `maxLength` counts Unicode code points.
Check JavaScript UTF-16 length, blank names, index alignment/uniqueness, sortedness
and request-dependent bounds in code.
