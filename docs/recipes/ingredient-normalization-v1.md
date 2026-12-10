<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Ingredient normalization V1

This contract covers the deterministic ingredient resolver and the indexed recipe response
that Android uses for expiry priority. The `suggestRecipes` callable sends submitted names
directly to Gemini ([#771](https://github.com/ShareMate-Swent/sharemate/issues/771)). The
[Gemini privacy note](gemini-privacy.md) describes its data flow. The Android request
snapshot remains the source of stock identity and freshness.

## Batch contract

`normalizeBatch(items, {signal}) -> Promise<Decision[]>` takes
`[{index, name}]` for 1–50 submitted ingredient names. `index` is the zero-based
position in the original `ingredients` request array, never a stock, household or
provider ID. A full batch is contiguous and unique. A subset sent to a resolver retains
its sparse original indexes. `name` is the submitted string, bounded by the existing
80 UTF-16 code unit limit and treated as data. The `queryCases` fixtures cover sparse
and empty resolver subsets. Cancellation aborts work and propagates to the caller.

Return exactly one decision per supplied index in input order:

- `{index, status: "resolved", ingredientKey, searchName}` identifies a lexicon entry.
  `ingredientKey` is a stable, language-independent lowercase ASCII slug for a specific
  food and meaningful form. `searchName` is its reviewed English search term, taken
  from the lexicon, with no commas or control characters.
- `{index, status: "ambiguous"}` means multiple plausible foods or insufficient evidence
  for a particular candidate. `{index, status: "unknown"}` means no viable candidate.
  Both leave the name unresolved and establish no new ingredient equivalence.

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
`propose(items, {signal})` function for the `proposerCases` fixtures. The hosted spelling
fallback was removed in [#774](https://github.com/ShareMate-Swent/sharemate/issues/774).

## Callable compatibility and expiry matching

After input validation, household authorization and quota reservation, `suggestRecipes`
sends each name with its original index as structured JSON. Commas stay inside the name.
The server computes `matchedIngredientIndexesV1` by sorting and deduplicating valid
`ownedIndex` values from the generated ingredient rows. These indexes refer to the
**original request**. The server derives the matching count and `usedIngredients` from
the same indexes.

- **Present and valid**, including `[]` — authoritative for this recipe. An empty array
  confirms no usable match.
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

The schemas validate shape. JSON Schema `maxLength` counts Unicode code points.
Check JavaScript UTF-16 length, blank names, index alignment/uniqueness, sortedness
and request-dependent bounds in code.
