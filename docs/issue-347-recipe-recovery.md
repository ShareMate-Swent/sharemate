<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Recipe failures, recovery and limited offline previews (#347)

## Scope and dependencies

This is a local implementation of [#347](https://github.com/ShareMate-Swent/sharemate/issues/347).
It starts from main `f9a39e901c824cb3a03c09752d5a248a75d0bf29` and explicitly
integrates #563 (`e5a5a26a69966d5e0cd52267c42d2c20426e28e1`, recipe details) and
#566 (`5c723607c21fb483c9418fe6521da9d6b92c3385`, BigInt suggestion counters).
The local dependency merge is `fe7c82fd719ade354469bceee84c65fdbf8179e1`.
The later main `35e0e126030131333aaf5586017fbb7686d99f21` is integrated separately
at `e4e216cb4588491710eddd03d7e0b902a1f0b2be` before #347-specific commits.
Changes for #347 follow that updated dependency base in dedicated commits. Pending options/ranking/expiry
PRs #493/#498/#558 are tested in a separate integration worktree; their implementation
is not imported into this branch. Publishing should wait for dependencies to merge,
or use a clearly documented stacked comparison; a main-targeted diff presently also
contains the identified dependency changes. No issue is automatically closed.

## Architecture and state

The existing MVVM/repository/navigation design, Firebase Auth/household gate,
request-time ingredient eligibility and entry-owned detail ViewModel are reused.
ViewModels depend on domain interfaces only. Firebase SDK exception mapping is in
`FirebaseRecipeFailures`; persistence is behind `RecipePreviewStore`. The production
composition root binds both repositories and preview storage to the resolved UID/home.

Flow: fridge explicit action -> graph-owned `RecipesViewModel` -> recipe repository
-> one eligible-inventory read -> authenticated callable -> atomic quota reservation
-> provider -> validated domain response -> live state + exempt metadata snapshot.
An empty inventory stops before the callable; a successful empty provider response
means no matches and replaces the snapshot with an empty batch. Inventory retrieval
failure is neither of those states. No new inventory-writing API is used.

Suggestions distinguish idle, loading, empty inventory, live success (including no
matches), refreshing previous content, metadata previews and typed failure with an
optional previous live result. A failed refresh preserves successful content and its
original retrieval timestamp. Offline transitions discard rich recipe data and retain
only exempt metadata. Details distinguish loading, success/partial data (from #346),
not loaded after cancellation/departure, and typed failure. Missing instructions and
missing optional fields stay explicit; content is never fabricated.

Duplicate submissions coalesce. Cancellation propagates; generation checks prevent
obsolete completions from replacing current state. Detail failures/retries do not
reload suggestions. Rotation retains graph/destination ViewModels. The saveable list
position is shared across success/refresh/failure/previews. Errors sit above the list
in a bounded scrollable area so a scrolled list cannot hide recovery. Accessible
card activation from #346 and string-resource recovery buttons are retained.

## Failure contract

`RecipeFailure` carries an allowlisted reason, optional `retryAfterMillis` and optional
`resetAtEpochMillis`. Neither ViewModel inspects Firebase classes or English exception
messages. Actual connectivity is a hint; request failures still decide their own state.
Network and timeout are distinct. The complete Android mapping also represents
unauthenticated, denied household access, invalid request/ID, unavailable recipe,
service, malformed response, cooldown, user daily quota, project daily quota,
provider quota, unclassified legacy quota, missing configuration and unexpected failure.

Callable errors keep standard Firebase codes and add this versioned details object:

```json
{"version":1,"reason":"user_daily","retryAfterMillis":12345,"resetAtEpochMillis":1796342400000}
```

The timestamp above is only an illustrative schema value, not a provider reset promise.
Backend reasons are `authentication`, `access`, `invalid_request`, `not_found`,
`configuration`, `service`, `malformed`, `timeout`, `cooldown`, `user_daily`,
`project_daily`, `provider_quota`. Metadata uses safe nonnegative Number integers,
never BigInt, tokens, provider payloads, document paths or identity values. Android
validates version, RPC-code/reason consistency and numeric bounds. Old clients can
still use standard codes; new clients handle old responses conservatively (generic
quota, unknown reset). Malformed suggestions now use `data-loss` instead of generic
`internal`; older clients still reach their safe generic error fallback.

Authentication recovery uses the existing sign-out/sign-in flow after local preview
cleanup. Access denial blocks further requests for that context, clears memory/disk
and offers the existing household membership refresh. Missing recipe offers return
navigation, not repeated retries. Provider quota has no invented reset or retry CTA.
Transient failures allow explicit retry. Reliable application cooldown disables retry
with a countdown; expiry only enables the action, never sends it. Reset display is
reserved for known application daily quotas. Known quota failures are retained through
offline/reconnection so a provider limit cannot accidentally become a transient retry. Timers use monotonic time; wall time is
for display. All messages are resources, not raw exceptions.

Request timeout covers inventory + callable (20 seconds); provider transport retains
its 8-second bound. Parent cancellation remains cancellation. A server reservation
may finish even after the Android caller cancels, so a retry can correctly encounter
server cooldown. No client-side counter can bypass the authoritative transaction.

## Quotas and security

Policies remain unchanged: suggestions 10/UID/UTC day, 30 seconds apart; details
20/UID/UTC day, 2 seconds apart, 60/project/UTC day. Detail user/project reservations
remain one atomic transaction, independent of suggestions. Provider attempts remain
charged on failure. Authentication, argument, household membership and configuration
checks precede reservations. No provider call follows a rejected reservation. Existing
Number/BigInt normalization from #566 is preserved, with no counter reset/migration.
Post-reservation service/timeout/malformed errors expose only the known remaining
application cooldown. Provider-account reset is unknown. Suggestions have no global
project cap: combined use by many UIDs, other account consumers and failed requests
can still exhaust the shared Spoonacular account. This change does not solve that risk. At the documented endpoint costs, allowing
10 ten-result suggestions per UID permits up to 11 points/UID/day, plus up to
60 points/day for project detail requests (and other account consumers). The currently
advertised free plan has 50 points/day, so the detail cap alone is not proof that the
provider allowance is sufficient; the actual project plan remains unverified.

Provider credentials stay in the server secret. Production endpoints are fixed HTTPS
hosts; no user provider URL or credential logging is introduced. Original source-link
validation/attribution and safe partial detail mapping are retained from #346. No
production API key, real provider transport, production counter or deployed security
rule is altered during automated validation.

## Offline decision and provider restrictions

Official sources inspected for this work:
- [Spoonacular terms](https://spoonacular.com/food-api/terms).
- [Spoonacular pricing/cache FAQ](https://spoonacular.com/food-api/pricing).
- [SwEnt M3](https://github.com/swent-epfl/public/blob/main/project/M3.md).

The terms require prior written permission for caching user-requested non-exempt
provider data, with a one-hour bound. ID, title and image URL are explicitly exempted.
The pricing FAQ's shorter cache guidance does not establish that this project has
written permission. The actual subscription/contract has not been established;
the author confirms no written caching authorization is currently known.

The author approved only a persistent **preview** cache: the latest validated batch
(maximum 10 IDs/titles/image URLs) plus the application's retrieval time, scoped to one
active authenticated UID/household. No ingredients, quantities, instructions, matching
counts, missing names, used ingredients or expiry rankings are stored. There is no
arbitrary TTL for exempt fields. This is partial offline usability, not complete
recipe offline support or evidence of full M3 offline compliance. Rich details are
available only as the active online destination state (including rotation), discarded
on connectivity loss and departure, and never persisted. Opening any detail offline,
including one previously opened, shows the connectivity requirement without a call.

The app already uses Firestore persistence (100 MiB configured) and SharedPreferences
for suitable local features; no Room/DataStore framework is introduced. Existing
backup/data-extraction rules exclude SharedPreferences. `recipe-previews` holds one
bounded JSON snapshot plus a local scope marker. Strict decoding rejects extra fields,
unsafe IDs/URLs, duplicates, excessive rows/text, invalid times and corrupt data.
Snapshot read/write/JSON work runs on IO. A short memory identity barrier never waits on disk;
serialized IO and version checks stop an old/cancelled queued write overwriting a
newer batch or another context. Failed refreshes preserve the previous snapshot;
successful empty responses deliberately replace it. A normal app restart preserves it.

Cache binding happens only after the locally available authenticated household
context is resolved. Sign-out, account/household change and known access revocation
invalidate the scope and delete/replace stored content. Old handles cannot read or
write the new context. Cleanup is attached to the common authentication repository
sign-out hook, not just the settings button; restored auth changes are reconciled
even before any household graph binds. The existing server-only membership observer
also invalidates inaccessible previews and live list/detail state. Locally cached
membership snapshots are not treated as proof of a remote revocation. Offline authorization is inherently limited: locally remembered
membership cannot prove current server permission. Unknown remote revocation while
fully offline cannot be detected; the UI must not claim current authorization or
current inventory matching. A known denial immediately invalidates cached content.

Previews show their retrieval time and warn they may not match the current fridge.
Image URLs are stored, but preview cards use a fallback image: opening previews or
reconnecting does not silently fetch CDN/provider content. Live recipe images disable
disk caching. Reconnection only updates local state; refresh remains explicit.
In the separately tested options integration, title sorting works locally from exempt
titles; expiry sorting is disabled for previews because the required data is absent.
The selected option is retained for subsequent live results in the same graph,
including configuration changes; process restart restores previews, not a persisted
option or detail navigation stack. This preserves the existing #498 lifetime. Selection/expiry data
is never smuggled into the persisted snapshot. Full offline ingredients/instructions
remain blocked pending provider permission and a separate approved policy.

## Verification map and limitations

New focused tests cover strict RPC mapping, whole-request timeout, one read/no writes,
cache schema/restart/identity/invalidation/corruption/latest-write ordering, cancellation,
previous-content preservation, duplicate prevention, quota countdowns, safe recovery UI
and real MainActivity/NavHost flows using controlled repository responses.

Automated end-to-end recovery scenarios: fridge failure -> explicit retry -> list;
list -> detail failure -> detail retry -> success -> same scrolled list; online list
and detail -> offline previews -> both previously opened/uncached details unavailable
-> reconnect without calls -> explicit refresh; known detail access denial clears list
and disk; settings and pre-household onboarding sign-out clear disk before welcome; Activity close/relaunch offline restores
only authenticated previews. A fresh-process identity-coordinator store test additionally
verifies disk persistence independent of Activity/ViewModel state. Robolectric Activity
restart is not a physical device/process-kill test and is reported as such.

Backend tests use injected transport and Firebase Auth/Firestore emulators with a demo
project. They verify structured metadata, JSON safety, known/unknown reset, concurrent
atomic reservations, UTC rollover, Number/BigInt handling and rejected/provider-failed
attempt accounting. No real Spoonacular requests are made by these tests.

Local results, exact commands, complete file list and criterion-by-criterion evidence
are recorded in the accompanying local validation report. Coverage thresholds and
Sonar exclusions are unchanged. JVM coverage alone cannot prove M3's combined main
coverage requirement (95%), Sonar gate, or required team E2E breadth. No local change
has a remote CI/Sonar verdict until an authorized publication triggers analysis.

### Required manual validation (not performed)

Use a separately authorized deployment of both recipe callables after dependency
integration/review. Do not deploy all functions, alter keys, reset counters, exhaust
quota, or disturb the author's existing Pixel session. Verify real sign-in, authorized
household and existing inventory; explicit live suggestions/details; disable network
manually; dated metadata-only previews, no offline details; restore network and verify
no automatic calls; explicit refresh; back/selected option/scroll/rotation; compare
inventory unchanged; sign out/switch context and verify prior previews disappear.
Use deterministic tests for quota/timeout/provider outage instead of damaging production.

The backend error contract and `getRecipeDetails` require deployment before new real
service behavior can be validated. Old deployed callables remain conservatively
supported but do not supply the new precise recovery timing. API 34 instrumentation,
TalkBack/large-font visual QA, real-provider validation, team offline acceptance and
global coverage/Sonar evaluation remain separate completion requirements. #347 must
not be marked complete on the strength of partial previews alone.

AI disclosure: OpenAI Codex (GPT-6) generated/modified this implementation, tests and technical
documentation and performed the listed automated checks. Human code ownership, manual
QA and review are still required; prior manual sorting checks do not validate #347.

### Recorded local validation (2026-12-03)

| Check | Feature branch | Separate recipe-PR integration |
| --- | --- | --- |
| Full debug JVM tests | 2,275 passed, no failures/errors/skips | 2,312 passed, no failures/errors/skips |
| Backend unit tests (Node 22) | 96 passed | 102 passed |
| Local Auth/Firestore integration | 7 passed | 7 passed |
| Targeted Android run before final SDK matrix | 155 passed | 183 passed |
| Additional SDK-mapping file, then included in full runs | 6 passed | 6 passed |
| JVM JaCoCo line coverage | 17,015/18,374 = 92.60% | 17,176/18,538 = 92.65% |

`testDebugUnitTest check lint ktfmtCheck jacocoTestReport assembleDebug` is the full
validation command; final logs and XML are retained in the local validation folder.
Release unit tests are `NO-SOURCE`, not additional passing tests. Android instrumentation
and real-provider/manual tests were not run. Lint reports 0 errors and 113 warnings in
each montage; the new ApplySharedPref notices concern intentional synchronous commits
on IO to order cache persistence/deletion, not disk work on Main. No lint/coverage
threshold or exclusion was relaxed. Node unit coverage reports 100% lines for the five
loaded recipe production modules; that does not cover all deployed function bindings.

Main `35e0e126` had successful remote test/lint/Sonar/APK and SonarCloud checks when
inspected. These results do not apply to the unpublished #347 commits. Human review,
API 34/TalkBack/real-provider QA, authorized function deployment and the full offline
policy/provider rights remain outside this local validation.
