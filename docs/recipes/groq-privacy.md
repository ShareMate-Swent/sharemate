<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Groq Free privacy and activation policy

`suggestRecipes` can use Groq for unresolved names after deterministic matching.
In `functions/index.js`, the callable only reads
`GROQ_INGREDIENT_NORMALIZATION_API_KEY` when
`GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED` is exactly `"true"`.
Keep the production flag unset or `false` until the four checks below are
completed and evidenced. The [original activation issue #748](https://github.com/ShareMate-Swent/sharemate/issues/748)
is unavailable. Track the release evidence under [#603](https://github.com/ShareMate-Swent/sharemate/issues/603).
Supply the key only through approved server-side configuration.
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

1. The release owner verifies Zero Data Retention for the actual Free
   project and `/openai/v1/chat/completions` in
   [Groq Data Controls](https://console.groq.com/settings/data-controls). Record
   the project, endpoint and result without exposing the key. Keep the fallback
   off if the setting cannot be verified.
2. Send only unresolved names with eligible food candidates. For the privacy
   check, apply NFKC and lowercase to a copy of each name. Exclude names containing
   `@`, `://`, `www.`, any of `( ) [ ] { }`, or a run of at least five decimal digits.
   Also exclude runs of at least seven decimal digits when only spaces, `+`, `-`
   or `.` occur between digits (Unicode dash punctuation is also covered). Filter before reserving Groq budget or sending
   a request. Keep the adapter checks for length, commas and control characters.
   Load the [privacy fixtures](groq-privacy.fixtures.json) in a backend unit test.
   Preserve the original name and index for
   [deterministic and Spoonacular handling](ingredient-normalization-v1.md#callable-compatibility-and-expiry-matching).
3. On the recipe suggestions screen, open **Ingredient matching privacy**.
   The member can read the disclosure and allow Groq for the current screen, or
   keep it off. Allowing it never starts a request. Suggestions and retries
   include `groqDisclosureVersion: 1` only after opt-in. Older clients omit the
   field and continue with deterministic normalization and Spoonacular. Release
   the callable update with its flag off before shipping the Android update.
4. The release owner records the Free plan, model limits, applicable
   [service terms](https://console.groq.com/docs/legal/services-agreement)
   and incremental Firebase costs before enabling the flag.
   [Groq's billing FAQ](https://console.groq.com/docs/billing-faqs) documents the
   Free-to-Developer upgrade. Keep the fallback off if the release cannot meet
   the zero-additional-cost requirement. Use no paid fallback.

Suggested disclosure: “When ingredient matching uses Groq, ShareMate sends selected
unrecognized food names and possible matches to Groq to improve recipe searches.
Account details, household identifiers, quantities and expiration dates stay out of
those requests. Avoid entering personal information in ingredient names.”

## Account verification and incremental cost

Use the production project's Groq organization in
[Data Controls](https://console.groq.com/settings/data-controls). Give the
release record the project name, endpoint, effective Zero Data Retention
setting (including its scope), and date. Check the actual organization plan,
applicable model terms and model limits for `openai/gpt-oss-20b` in the Groq
console. Groq documents ZDR availability and the Free plan separately. Public
documentation supplies no evidence about this project's settings or allowance.
Do not include keys or request contents in the release record.

The existing callable caps granted Groq attempts at two per user and 15 per
project per UTC day, with a 30-second project cooldown and a two-second
reservation-plus-request window. At most 465 granted attempts in 31 days
correspond to up to 930 counter writes and 930 seconds of eligible request
windows before considering concurrent execution. Each reservation evaluation
reads two documents. Refused evaluations and transaction retries can add runtime and reads
beyond the 930 reads for 465 attempts with one evaluation each. No second
callable is used. The paid infrastructure exposure is extra Cloud Run compute
and memory time, outbound HTTPS traffic, Firestore operations and any billable
diagnostics. The same caps leave Spoonacular's request budget unchanged.

In Google Cloud Billing, check recent Cloud Run, Firestore, network and logging
usage for `sharemate-swent`, including usage sharing the billing account's free
allowances. Use the callable's actual CPU and memory allocation and the regional
rates to estimate marginal cost. A budget alert reports spend but does not
stop it. Record the baseline, calculation and decision before any activation.
[Cloud Run pricing](https://cloud.google.com/run/pricing),
[Firestore pricing](https://firebase.google.com/docs/firestore/pricing),
[Cloud Logging pricing](https://cloud.google.com/stackdriver/pricing) and
[budget behavior](https://cloud.google.com/billing/docs/how-to/budgets).
