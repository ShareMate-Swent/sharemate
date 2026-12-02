<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Recipe details and instructions (#346)

## Scope and architecture

The feature starts independently from `main` at `d09b0fbd` and incorporates the
subsequent `main` snapshot `f9a39e90` before delivery. #338/#342 and service PR
#489 are integrated in main. It does not include the pending ranking/options/expiry
PRs #493 (`85774e52`), #498 (`e53b4bf5`) or #558 (`d18c8e7c`). Their effective
compatibility is validated separately, not by importing their changes into this PR.

Data flow:

`RecipeCard` → existing Navigation destination `recipes/detail/{recipeId}` →
entry-owned `RecipeDetailViewModel` → household-bound `RecipeDetailRepository` →
`FirebaseRecipeDetailRepository` → authenticated `getRecipeDetails` callable →
Spoonacular → bounded response mapping → domain model → Compose detail content.

The ViewModel imports the repository interface and domain values, not Firebase.
Production creates the real Firebase adapter in MainActivity. Deterministic fake
repositories exist only as test lambdas/fixtures. Suggestions and inventory writes
are not part of the detail repository interface.

## Provider contract

Official documentation inspected on 2026-12-02:
https://spoonacular.com/food-api/docs#Get-Recipe-Information
https://spoonacular.com/food-api/docs#Get-Analyzed-Recipe-Instructions

One on-demand request to `GET https://api.spoonacular.com/recipes/{id}/information`
provides `id`, `title`, `image`, `extendedIngredients` (`name`, `amount`, `unit`,
`original`), `analyzedInstructions` (section `name`, ordered `steps` with `number`
and `step`), `instructions` and `sourceUrl`. No details are prefetched for the list.
The endpoint example permits empty analyzed instructions and optional data.

All optional add-ons (`includeNutrition`, `addWinePairing`, `addTasteData`) are
explicitly false. The documented base cost is **1 point per information request**;
add-ons have additional costs. A ten-result ingredient search costs **1 + 10 ×
0.01 = 1.1 points**. Neither endpoint is assumed to have the same quota cost merely
because each uses one HTTP request.

IDs are canonical positive decimal strings at the callable boundary. The provider
accepts a numeric recipe ID. The application's maximum is JavaScript's exact safe
integer (9,007,199,254,740,991), an application/JSON representation bound rather than
a claimed provider-specific maximum. No user-supplied provider URL is accepted.
The returned numeric ID must equal the requested ID; title is required and bounded.

## Approved quota and security

The author approved this separate policy during implementation:

- 20 detail attempts per UID per UTC day.
- 2,000 ms minimum between detail attempts for one UID, including across midnight.
- 60 detail attempts per UTC day for the entire project.
- Atomic UID and project reservations in one Firestore transaction, before HTTP.
- Attempted provider calls are charged conservatively even on provider failures,
  timeouts or malformed responses. No refunds; no transparent provider retries.
- Auth, input, membership, missing configuration and quota rejections do not invoke
  the provider or increment the detail allowance.

Limits are centralized in `recipe-detail-budget.js:DETAIL_POLICY`. Suggestions keep
exactly their existing 10/day/UID and 30-second policy. Detail opening immediately
after suggestions is possible because the collections/allowances are separate.

The detail limiter accepts exact safe integers read either as Number or BigInt,
matching the composition root's `useBigInt: true` Firestore setting. Lossy integer
values and string coercions fail closed. Both the unit regression and the real
Firestore emulator test exercise this runtime representation.

The shared account remains at risk: a maximum of 60 base detail points plus up to
11 suggestion points per active UID/day can exceed the account's actual allowance,
which has not been inspected or changed. Other applications/functions using the
same key can also consume it. The project cap protects detail usage only; it is
not a global budget for all Spoonacular endpoints. Provider 402/429 is surfaced as
a typed quota failure. No plan-specific allowance is assumed.

Only authenticated household members can request details. `isId` is reused for the
household boundary. UID hashes identify budget documents in the Admin-only
`recipeDetailBudgets` root collection; existing rules deny client reads/writes,
including a member's own budget (verified with an emulator-issued token). No new
Firestore rules, queries or indexes are needed. The callable uses the existing
server-side Secret Manager binding in `europe-west6`; credentials never enter the
Android model, URLs, response payload or diagnostics. Redirects are rejected.

## Partial data and errors

Required identity and title are strict; a mismatch/malformed required response is
`data-loss`. Optional absent/invalid images and sources become null. Only absolute
HTTPS URLs with a host and without embedded credentials are exposed, checked again
on Android and immediately before launching the browser. Missing browser activities
and security exceptions produce visible feedback, not a crash. HTTPS does not
certify external content.

Missing quantities/units are null. Ingredient names and original descriptions are
preserved; amount/unit fields are displayed only when present, with locale-aware
number formatting. Missing ingredient lists have an explicit message. The provider
mapper skips unusable ingredient/step rows and marks content partial. Array order
is preserved, including original step numbers; missing numbers are not fabricated.
Bounds: 250 ingredients, 50 sections, 250 total steps, bounded strings and a
1,000,000-character provider-body ceiling. Truncated/dropped optional content is
marked partial; it is never presented as a complete preparation sequence.

Structured analyzed instructions are preferred. Only when no usable structured
steps remain is the bounded `instructions` field used as a fallback. Android turns
HTML into plain text (including entities), without a WebView, active links, remote
HTML rendering or invented steps. If neither representation is usable, the screen
explicitly says instructions are unavailable. Android independently validates the
callable structure; malformed backend structures return a typed malformed failure.

Typed failures: authentication, access denial, invalid ID, not found, offline,
service, timeout, quota, configuration and malformed response. Only transient
network/service/timeout/malformed errors offer a detail retry. Quota/access/identity
failures retain a back action and clear feedback rather than an immediate retry
loop. Retrying calls only the failed detail; it never reloads suggestions.

## Navigation, lifecycle and #347

Every summary card has one labelled activation action. Its image has no nested
retry action; the shared image component retains image retry on the detail screen.
Callbacks are required so missing navigation wiring fails compilation.

The existing NavHost receives only the stable recipe ID. Household/user context is
bound by its existing session/household composition root. `launchSingleTop` handles
rapid taps. The detail ViewModel belongs to the detail back-stack entry; successful
state survives rotation without re-requesting. A new identity replaces the pending
job, generation checks and cancellation prevent stale results, and leaving or
session/household teardown cancels pending work. No persistent cache is introduced. Detail image requests explicitly disable Coil disk-cache
reads and writes; the existing summary-image policy is unchanged.

The suggestions entry stays on the back stack. Its graph-scoped request/presentation
state and saveable LazyColumn position survive detail navigation. Returning does
not fetch suggestions or reset options. Compatibility tests separately exercise
pending #498/#558 state; these options are not reimplemented here.

The approved memory-only policy is not offline persistence. Uncached details need
network access; #347's wider cache/freshness policy remains outside this story.
Retaining one destination's loaded state across rotation is explicitly distinguished
from an offline cache. Loaded state is cleared with its user/household/destination.

## Acceptance criteria and verification map

Targeted recipe/navigation tests: 95 passing on the feature branch; 132 passing
in the separate dependency integration. Full debug JVM suites: 2,224 and 2,261
passing respectively, with no failures, errors or skips. Node.js 22 unit suites:
86 on the feature branch and 92 with dependencies. Auth/Firestore integration:
6 passing, including the detail test in production BigInt-read mode.

Exact commands, build/check results and coverage limitations are recorded in the
delivery report.
No row below implies that a real-provider manual test occurred.

| Criterion | Implementation | Evidence / release boundary |
| --- | --- | --- |
| Whole-card action using stable ID | RecipeCard, MainActivity detail route | Card semantics and double-activation navigation tests |
| Header/image, ingredients/amounts and ordered preparation | Detail model/decoder/content; shared RecipeImage | Backend mapping, repository decoding, Compose content tests |
| Honest missing/partial content | Optional mapping, partial flag, absence messages | Missing quantities/images/source/instructions, HTML fallback, bounds and large-font tests |
| Safe source action | recipeHttpsUrl and openRecipeSource | Invalid schemes, credential URL, browser failure and UI action tests |
| Loading, typed errors and recovery | Detail result/error model and content | Callable/adapter failure mapping and per-category UI tests |
| Detail-only retry, no inventory mutation | Dedicated repository and ViewModel | Retry/recovery navigation tests; no inventory write API in contract |
| Preserved list/options/scroll and rotation | Existing stack and entry-owned state | End-to-end controlled-data navigation plus separate dependency integration tests |
| Repository-only ViewModel, real production adapter | MainActivity factory and detail interface | Adapter request contract, deterministic ViewModel tests and import inspection |
| Auth, household, validated ID, mandatory atomic quota | getRecipeDetails, detail budget helper | Unit rejection tests and Auth/Firestore concurrency/client-rule tests |
| Mapping/error/cancellation coverage | Dedicated backend and Android tests | Required/optional fields, legacy absence, obsolete results and teardown |
| UI/navigation failure, retry and lifecycle | Detail screen and existing navigation | Compose, sign-out, same-user household switch and return tests |
| E2E + real Spoonacular manual validation | Controlled-data fridge → list → detail → back test | Automated path verified separately; real manual criterion **not completed** |

## Deployment and manual verification (not executed)

Read-only live metadata confirmed `suggestRecipes` ACTIVE on Node.js 22, bound to
SPOONACULAR_API_KEY version 1; version 1 is ENABLED. `getRecipeDetails` is not deployed.
The existing emulator is connected. No production request, secret-value read, deployment,
APK installation, emulator reset, source-site opening or manual verification was
performed by this implementation task.

After explicit author approval, the deployment command from this worktree is:

```sh
npx firebase-tools@15.37.0 deploy --project sharemate-swent --only functions:getRecipeDetails
```

It deploys only the new callable, reusing the approved secret binding and centralized
quota policy; review any runtime secret-access grant requested by the CLI. It does
not deploy rules or replace suggestRecipes. Confirm the function's ACTIVE state and
binding afterward. Build the Android app from the reviewed source with
`./gradlew assembleDebug`; installation/relaunch on the personal emulator needs to
be coordinated to preserve its manual session.

A separate pre-existing integration finding remains outside #346: the suggestion
limiter validates stored counters with Number-only predicates while the deployed
composition root configures BigInt reads. A deterministic probe of the current
helper rejects an otherwise eligible existing BigInt budget as `internal`. Its
policy and implementation have been left unchanged as requested; review and fix
that issue separately before relying on repeat real suggestion loads. No live
provider call was made to reproduce it.

The author must then sign in, use an authorized household and real ingredients,
request suggestions, open a real recipe, check available quantities/steps/source,
and return to verify sorting/scroll. Provider absence cases are valid outcomes,
not grounds to substitute fake data. The real-data acceptance criterion stays
unverified until that test is actually completed.

AI assistance: OpenAI Codex implemented and reviewed the feature and tests, and ran
the automated checks listed in the delivery report. The author approved the quota
policy and supplied requirements; no personal source review or manual test of this
revision is asserted on their behalf.
