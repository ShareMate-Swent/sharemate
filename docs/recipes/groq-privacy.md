<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Groq Free privacy and activation policy

The optional ingredient-normalization fallback stays disabled until the Free project,
endpoint and release configuration pass the checks below.

## What Groq receives and retains

Groq receives one bounded batch of unresolved ingredient names, batch indexes and
candidate keys. Requests omit account and household identifiers, quantities, expiry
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

1. Confirm Zero Data Retention is available and enabled for the actual Free project
   and chosen chat completions endpoint. Keep the feature off if this cannot be verified.
2. Send only candidate-backed food-name tokens. Exclude names with indicators of
   personal or free-form content, such as email addresses, URLs or annotations.
   Apply the existing deterministic and Spoonacular query rules to those inputs.
   The current adapter checks structure, length, commas and control characters. Validate the
   additional filtering before enabling fallback.
3. Show the privacy disclosure to members before the release can send their names
   to Groq. Keep the fallback disabled until the disclosure is available.

Suggested disclosure: “When ingredient matching uses Groq, ShareMate sends selected
unrecognized food names and possible matches to Groq to improve recipe searches.
Account details, household identifiers, quantities and expiration dates stay out of
those requests. Avoid entering personal information in ingredient names.”
