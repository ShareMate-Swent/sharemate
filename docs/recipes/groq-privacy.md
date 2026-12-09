<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Groq Free privacy and activation policy

The optional ingredient-normalization fallback stays disabled until the Free project,
endpoint and release configuration pass the checks below.

## What Groq receives and retains

Groq receives one bounded batch of unresolved ingredient names, batch indexes and
candidate keys. Requests omit account and household identifiers, quantities, expiry
dates, stored inventory IDs and recipe history. ShareMate logs only operational
outcomes and never includes the API key or request and response content in its logs.

Groq says it does not train models for its own purposes on customer data. Groq may
retain inference inputs and outputs for up to 30 days for reliability and abuse
investigations, subject to legal retention requirements. Zero Data Retention
prevents this content retention on eligible endpoints. Groq still retains usage
metadata. See [Groq data controls](https://console.groq.com/docs/your-data) and
[Groq Trust Center](https://trust.groq.com/faq).

## Activation checks

1. Confirm Zero Data Retention is available and enabled for the actual Free project
   and chosen chat completions endpoint. Keep the feature off if this cannot be verified.
2. Send only candidate-backed food-name tokens. Exclude names with indicators of
   personal or free-form content, such as email addresses, URLs or annotations,
   and use the existing Spoonacular fallback for excluded inputs. The current
   adapter checks structure, length, commas and control characters. Validate the
   additional filtering before enabling fallback.
3. Show the privacy disclosure to members before the release can send their names
   to Groq. Keep the fallback disabled until the disclosure is available.

Suggested disclosure: “When ingredient matching uses Groq, ShareMate sends selected
unrecognized food names and possible matches to Groq to improve recipe searches.
Account details, household identifiers, quantities and expiration dates stay out of
those requests. Avoid entering personal information in ingredient names.”
