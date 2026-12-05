<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Ingredient normalization V1

This contract extends the existing `suggestRecipes` callable. Spoonacular supplies the
recipes, counts, IDs, images and details. Groq Free is an optional spelling and language
fallback, disabled by default. The Android snapshot remains the source of stock identity
and freshness. No new callable, paid fallback, inventory writes or offline data fields.

## Batch contract

`normalizeBatch(items, {signal}) -> Promise<Decision[]>` takes
`[{index, name}]` for at most 50 submitted ingredient names. `index` is the zero-based
position in the original `ingredients` request array, never a stock, household or
provider ID. A full batch is contiguous and unique. A subset sent to a resolver retains
its sparse original indexes. `name` is the submitted string, bounded by the existing
80 UTF-16 code unit limit and treated as data. Cancellation aborts work and propagates
to the caller. An optional provider timeout instead leaves unresolved items unchanged.

Return exactly one decision per supplied index in input order:

- `{index, status: "resolved", ingredientKey, searchName}` identifies a lexicon entry.
  `ingredientKey` is a stable, language-independent lowercase ASCII slug for a specific
  food and meaningful form. `searchName` is its reviewed English Spoonacular query term,
  taken from the lexicon, with no commas or control characters. Never use model text as
  a search term.
- `{index, status: "ambiguous"}` means multiple plausible foods or insufficient evidence
  for a particular candidate. `{index, status: "unknown"}` means no viable candidate.
  Both retain the submitted name for the query and establish no new ingredient equivalence.

The deterministic resolver accepts exact normalized aliases, then evaluates bounded edit
distance over whole names including multiword entries. An automatic correction requires a
small distance, a clear lead over other distinct food keys and preservation of meaningful
qualifiers. Exact aliases that conflict are ambiguous. Tune thresholds against held-out
typos. Do not equate green onion with onion, whole milk with skim milk, or apple with
applesauce. Check the 80-unit bound and control characters after canonical lookup as well.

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
remain unknown. No provider prompts or responses are persisted or logged.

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
Use safe integer reads with Firestore BigInt support. Reserve immediately before
dispatch and count failed dispatched attempts. A late reservation must not dispatch after
the deadline. Keep any reservation already committed to avoid unsafe refunds. A budget refusal,
storage failure, missing key, bad response, timeout or 429 skips the optional
corrections. The Groq gate does not replace the existing Spoonacular reservations.
Free inference does not guarantee zero incremental Firebase costs. Production
activation requires a separate cost decision.

## Callable compatibility and expiry matching

Keep the existing request shape. Build one Spoonacular query with resolved search
names and unresolved originals. Deduplicate query strings without dropping original
indexes from the local mapping. Keep the provider's counts and the existing result cap.

An enhanced recipe may contain `matchedIngredientIndexesV1`, an ascending array of
unique indexes into the **original request**. Build it only from valid structured
`usedIngredients` evidence. Resolve provider names using deterministic exact lexicon
aliases, then join with the accepted food keys. Exact normalized original-name matches
remain valid for unresolved names. Never match by title, counts or substring. A
canonical match expands to every corresponding original index. If usage metadata is
malformed, retain the recipe and emit no positive match or provider text in diagnostics.

- **Present and valid**, including `[]` — authoritative for this recipe. An empty array
  confirms no usable match. For malformed usage on the enhanced path, emit `[]`.
- **Absent** — legacy response. Use the existing conservative name match if the legacy
  usage is valid. No usable legacy metadata means no expiry priority.
- **Present but invalid** — ignore the complete array and use the same legacy fallback.
  Reject out-of-range indexes, duplicates, unsorted arrays and invalid types.

Android maps indexes back to its immutable request snapshot, including all visible
stock rows sharing that query name. A recipe gains priority only when a mapped stock
is `EXPIRES_SOON`. Preserve original names, identities and expiry status, the default
order, stable ties, the title sorts, cancellation and the existing no-write behavior.

## Parallel implementation ownership

| PR | Owns | Interface and acceptance |
| --- | --- | --- |
| P1 | `functions/ingredient-normalizer.js`, sibling lexicon and unit tests | Export `normalizeBatch(items, {signal})` on a normalizer with an injected optional proposer. Export `exactIngredientKey(name)` for provider metadata. Pass the text fixtures, reject qualifier changes and never require a typo to be an exact alias. |
| P2 | `functions/ingredient-groq.js`, `functions/ingredient-normalization-budget.js`, their tests and any counter-only rules | Export `createGroqProposer({key, transport})` returning `propose`, and `reserveNormalizationAttempt(db, uid, nowMillis)`. Test schema, timeouts, disabled mode, malformed and rejected proposals, atomic concurrency, cooldown and UTC reset. |
| P3 | Android recipe index decoder, `FirebaseRecipeRepository.kt` and repository tests | Decode `matchedIngredientIndexesV1(value, submittedCount)` as a validated index list or null. Test duplicate stocks, empty versus absent, invalid indexes, legacy behavior and no extra calls or writes. |
| P4 | `functions/index.js`, `functions/recipes.js` and callable tests | Compose P1 and gated P2, emit indexed metadata and test one Spoonacular call, auth and quota preservation, malformed usage isolation and fallback with Groq simulated. |

P1, P2 and P3 can start from this contract independently with test doubles. P4
integrates their outputs after the existing expiry and recovery repository changes
are stable (#592 and #579). Keep each PR below 1,000 changed lines including tests.

The schemas validate shape. Check index uniqueness and alignment across objects,
sortedness, request-dependent bounds, trimmed names and UTF-16 limits in code.
