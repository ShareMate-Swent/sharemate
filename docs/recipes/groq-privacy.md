<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Groq Free privacy and activation policy

`suggestRecipes` can use Groq for unresolved names after deterministic matching.
In `functions/index.js`, the callable only reads
`GROQ_INGREDIENT_NORMALIZATION_API_KEY` when
`GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED` is exactly `"true"`.
Keep the production flag unset or `false` until all four checks are completed
and evidenced in [#748](https://github.com/ShareMate-Swent/sharemate/issues/748),
the activation issue assigned to `@inespuiattimartinez` under #603. Supply the
key only through approved server-side configuration.
When the flag is off or the key is missing, deterministic normalization and
Spoonacular still work.

## What Groq receives and retains

Groq receives one bounded batch of unresolved ingredient names, batch indexes and
candidate keys. Requests omit account and household identifiers, quantities, expiration
dates, stored inventory IDs and recipe history. Any ShareMate diagnostics must
contain only operational outcomes and omit the API key and request or response content.

Groq says it does not train models for its own purposes on customer data. For
routine inference, Groq says it does not retain inputs and outputs by default. It may log content
for reliability and abuse investigations for up to 30 days, subject to legal
retention requirements. Zero Data Retention opts out of this logging for eligible
endpoints. Groq still retains usage metadata, and supported models may cache prompt
prefixes in volatile memory for a few hours even with Zero Data Retention enabled.
See [Groq data controls](https://console.groq.com/docs/your-data) and the
[Groq Trust Center FAQ](https://trust.groq.com/faq).

## Activation checks

1. The assignee of #748 verifies Zero Data Retention for the actual Free
   project and `/openai/v1/chat/completions` in
   [Groq Data Controls](https://console.groq.com/settings/data-controls). Record
   the project, endpoint and result without exposing the key. Keep the fallback
   off if the setting cannot be verified.
2. Send only unresolved names with eligible food candidates. For the privacy
   check, apply NFKC and lowercase to a copy of each name. Exclude names containing
   `@`, `://`, `www.`, any of `( ) [ ] { }`, or a run of at least five ASCII digits.
   Also exclude runs of at least seven ASCII digits when only spaces, `+`, `-`
   or `.` occur between digits. Filter before reserving Groq budget or sending
   a request. Keep the adapter checks for length, commas and control characters.
   Load the [privacy fixtures](groq-privacy.fixtures.json) in a backend unit test.
   Preserve the original name and index for
   [deterministic and Spoonacular handling](ingredient-normalization-v1.md#callable-compatibility-and-expiry-matching).
3. Show the disclosure on the Android recipe suggestions screen before the first
   request that can use Groq. Put the copy in Android string resources.
4. The assignee of #748 records the Free plan, model limits, applicable
   [service terms](https://console.groq.com/docs/legal/services-agreement)
   and incremental Firebase costs before enabling the flag.
   [Groq's billing FAQ](https://console.groq.com/docs/billing-faqs) documents the
   Free-to-Developer upgrade. Keep the fallback off if the release cannot meet
   the zero-additional-cost requirement. Use no paid fallback.

Suggested disclosure: “When ingredient matching uses Groq, ShareMate sends selected
unrecognized food names and possible matches to Groq to improve recipe searches.
Account details, household identifiers, quantities and expiration dates stay out of
those requests. Avoid entering personal information in ingredient names.”
