<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Groq Free privacy and activation policy

The Groq adapter has no production caller in `functions/index.js`. For the
integration in [#602](https://github.com/ShareMate-Swent/sharemate/issues/602),
keep the production `GROQ_API_KEY` secret unset and supply no key to
`createGroqProposer` until all activation checks are recorded. The adapter returns
no proposals when its key is missing.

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
prefixes in volatile memory for a few hours. See [Groq data controls](https://console.groq.com/docs/your-data) and
[Groq Trust Center](https://trust.groq.com/faq).

## Activation checks

1. The #602 release owner verifies Zero Data Retention for the Free project and
   the chat completions endpoint in [Groq Data Controls](https://console.groq.com/settings/data-controls).
   Record the project, endpoint and result in #602 without exposing the key. Keep
   the fallback off if the setting cannot be verified.
2. Send only unresolved names with eligible food candidates. For the privacy
   check, apply NFKC and lowercase to a copy of each name. Exclude names containing
   `@`, `://`, `www.`, any of `( ) [ ] { }`, or a run of at least five ASCII digits.
   Keep the existing adapter checks for length, commas and control characters.
   [Privacy fixtures](groq-privacy.fixtures.json) specify the filter examples.
   Preserve the original name and index for
   [deterministic and Spoonacular handling](ingredient-normalization-v1.md#callable-compatibility-and-expiry-matching).
3. In #602, show the disclosure on the Android recipe suggestions screen before
   the first request that can use Groq. Put the copy in Android string resources.
   The release owner also records the cost review in #602 before setting the key.

Suggested disclosure: “When ingredient matching uses Groq, ShareMate sends selected
unrecognized food names and possible matches to Groq to improve recipe searches.
Account details, household identifiers, quantities and expiration dates stay out of
those requests. Avoid entering personal information in ingredient names.”
