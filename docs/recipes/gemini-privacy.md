<!-- Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com> -->
<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Gemini privacy note for recipes

`suggestRecipes` generates recipe suggestions with the Gemini API
([#771](https://github.com/ShareMate-Swent/sharemate/issues/771)). `getRecipeDetails`
uses the same API to generate quantities and preparation steps for a saved suggestion
([#772](https://github.com/ShareMate-Swent/sharemate/issues/772)). This note records what
leaves ShareMate, the API tier the team chose and the provider terms that apply to it.

## What Gemini receives

For each explicit suggestion request, `suggestRecipes` sends one `generateContent`
request from the backend to the fixed HTTPS Gemini endpoint. The request contains:

- the ingredient names the user submitted (at most 50 names of at most 80 characters,
  validated by `functions/ingredient-limits.js`), with their positions in the list;
- a fixed system instruction and response schema written by ShareMate.

`getRecipeDetails` checks household membership and reads the saved suggestion. When
complete details are missing, it sends the stored recipe title and ingredient names with
a fixed instruction and schema. The backend validates Gemini's quantities and preparation
steps and stores complete details in Firestore. Later openings read them there.

Both callables validate Gemini's output as untrusted data. Neither prompt includes the
UID, display name, email, household ID, stock quantities, expiry dates, photos or any
other fridge field. The API key is the `GEMINI_API_KEY` Cloud Functions secret. It stays
on the server and out of logs.
ShareMate logs no prompt or response text.

Ingredient names are free text typed by users. The suggestions screen should therefore tell
users not to enter personal information in item names.

## Chosen tier and provider terms

The team chose the **free (unpaid) Gemini API tier**. Facts below come from the
[Gemini API Additional Terms of Service](https://ai.google.dev/gemini-api/terms)
(effective 23 March 2026), the [rate limits page](https://ai.google.dev/gemini-api/docs/rate-limits)
and the [available regions page](https://ai.google.dev/gemini-api/docs/available-regions),
read on 10 December 2026. Check them again before each release.

- **Data use on unpaid services.** Google uses submitted content and generated responses to
  provide, improve and develop its products and machine learning technologies. Human
  reviewers may read, annotate and process API input and output, after it is disconnected
  from the account, API key and Cloud project. The terms say not to submit sensitive,
  confidential or personal information to unpaid services. They state no retention period.
- **Data use on paid services.** Google does not use prompts or responses to improve its
  products. It logs them for a limited period only to detect Prohibited Use Policy
  violations, and the Data Processing Addendum applies. The Gemini API counts as paid only
  through a Cloud project with an active billing account.
- **Users in Switzerland, the EEA and the UK.** The terms allow *only Paid Services* when an
  API client is made available to users in the EEA, Switzerland or the United Kingdom. For
  those users, the paid data-use terms apply even to unpaid quota.
- **Age.** API users must be 18 or older. API clients directed at, or likely to be used by,
  people under 18 are not allowed.
- **Availability.** Switzerland is listed as an available region.
- **Rate limits.** Limits apply per Cloud project, not per API key. Each limit (requests
  per minute, tokens per minute, requests per day) is enforced separately. Daily quotas
  reset at midnight Pacific time. The page gives no free-tier numbers for the Flash models.
  It points to the project's
  [rate-limit view in AI Studio](https://aistudio.google.com/rate-limit). Every household
  shares one project quota. A rejected request (HTTP 429) is shown as the existing
  `provider_quota` error.

## Open release checks

1. **Tier versus Swiss users (blocking).** ShareMate is built for users in Switzerland, so
   the free tier conflicts with the clause above. Before release, the team must either
   enable billing on the Gemini project (paid tier), or record a reasoned decision that the
   clause does not apply to this deployment. Do not release to Swiss, EEA or UK users on the
   free tier without that decision.
2. Read the free-tier quotas of the chosen model in AI Studio. Record them here with the
   date, and check that `reserveRecipeRequest` keeps household traffic within them.
3. Confirm that sending fridge ingredient names is acceptable under the chosen tier's
   data-use terms, and add the in-app notice about personal information in item names.
4. Confirm the 18+ requirement against the app's audience.
