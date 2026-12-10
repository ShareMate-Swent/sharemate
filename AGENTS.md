<!-- Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com> -->
<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->

# AGENTS.md

Durable rules for any AI agent (and human) working in this repository. Read this before acting.
Writing them down also helps the human team agree on how we build. The [README](README.md)
explains what the app does and how it is put together; this file says how to change it.

## The app

ShareMate (`com.android.sharemate`) is a single-module Android app in Kotlin and Jetpack Compose,
built with **MVVM** on a Firebase backend (Auth, Firestore, Storage, Cloud Functions, Cloud
Messaging). `compileSdk`/`targetSdk` 34, `minSdk` 28, JDK 17.

```
app/src/main/java/com/android/sharemate/
├── MainActivity.kt          creates the repositories and most ViewModels, hosts navigation
├── ShareMateApplication.kt  app-scoped objects: sync status, food catalog, image selector
├── model/<feature>/         data layer: repository interface + Firebase/local implementation
├── ui/<feature>/            Compose screens, their ViewModels, <Feature>Layout sizes
├── ui/navigation/           routes, bottom bar, deep links, per-tab graphs
├── ui/components/           shared widgets      ui/theme/  colours, Dimens, type, shapes
├── notifications/           local notifications and push handling
└── resources/C.kt           shared test tags
app/src/test/                unit + Robolectric tests (fakes next to the model package)
app/src/androidTest/         instrumented, Firebase-emulator and end-to-end tests
functions/                   Cloud Functions (Node.js 22, europe-west6) and their tests
firestore.rules, storage.rules, firestore.indexes.json
docs/                        design notes for the hard parts (offline policy, receipts, finance, recipes)
```

Features: `auth`, `household`, `item`/`fridge`, `barcode`, `ocr`, `receipt`/`receipts`, `staging`,
`finance`, `recipes`, `catalog`, `chat`, `incident`, `image`/`photo`, `profile`, `sync`, `push`.

## Architecture rules

- Keep the **MVVM** separation. **ViewModels never import Firebase** or a repository
  implementation; they depend on repository interfaces passed through the constructor. Firebase
  lives only in `model/`.
- Compose screens render a UI state and forward user actions as callbacks. No Firestore, network
  or persistence logic in composables.
- ViewModels expose state as `StateFlow` and launch work in `viewModelScope`. Screens collect it
  with `collectAsStateWithLifecycle()`, never `collectAsState()`.
- A new repository gets an interface, a Firebase implementation and a fake in `app/src/test/`
  (see `FakeItemRepository`). Keep fakes faithful to the real implementation.
- Repositories that do blocking work receive their `CoroutineDispatcher` in the constructor so
  tests control it. `suspend` does not change the dispatcher: never block the main thread.
- There is no DI framework. Wire new repositories in `MainActivity` (or `ShareMateApplication`
  if they must outlive an activity, e.g. survive a rotation) and pass them down.
- One place per shared flow: reuse an existing flow (photo picking, sign-up, retry) instead of
  copying it into another screen.
- Do not edit generated code.

## Code conventions

- **No inline values** when a shared object exists:
  - sizes from `ui/theme/Dimens` (app-wide) or the feature's layout object (`FridgeLayout`,
    `ChatLayout`, `SettingsLayout`, ...);
  - colours from `ui/theme`; text from string resources (`strings.xml` or the feature's
    `<feature>_strings.xml`), including spacing such as the space after a currency;
  - Firestore collection and field names from `FirestoreCollections` and the feature's fields
    object; test tags from `C.Tag` or the feature's `*TestTags` object;
  - a number used by two features is one named constant (e.g. the cents factor).
- **KDoc** on every new public class, screen, function, test-tags object and tag.
- Keep functions short and single-purpose, avoid deep nesting (especially around Firestore
  listeners and retries). A composable with many parameters takes a state object.
- Avoid `!!` without a clear invariant, speculative abstractions, unrelated refactors and new
  dependencies without a reason.
- Formatting is enforced by ktfmt; do not hand-format.

## Offline, data and security rules

The full policy is [docs/offline-online-policy.md](docs/offline-online-policy.md); read it before
touching anything that writes shared data. In short:

- **Local first.** Reads come from the Firestore cache; writes are applied locally and queued. A
  user action never waits for a server round trip when Firestore can queue the write.
- Edits use `update()` with only the changed fields plus `lastEditedBy`/`lastEditedAt`; never
  `set(..., merge)` on an existing item (it would recreate a deleted one).
- Disable an action offline only if it needs a service outside Firestore, server arbitration or a
  Storage upload, and always explain why with a visible message.
- Retries are idempotent: same id, same payload. Work that must survive the process (Storage
  uploads, callables) goes through WorkManager (`model/staging`, `WorkManagerManualDebtQueue`).
- Shared data shows its state (synced, pending, rejected) through `model/sync`.
- Treat Firestore and network data as untrusted: handle errors, offline, missing and malformed
  values without crashing.
- **Security:** Firestore and Storage rules must never trust a client-provided uid, name,
  timestamp or URL; rules are not filters, so queries must match them. Never log sensitive values
  and never commit secrets, keystores or `local.properties`. API keys for external services live
  in Cloud Functions secrets (e.g. `GEMINI_API_KEY`), never in the app.

## Build and test commands

| Command | When |
|---|---|
| `./gradlew ktfmtFormat` | Before every commit |
| `./gradlew check` | Unit and Robolectric tests + Android lint; must be green |
| `./gradlew ktfmtCheck` | Formatting check run by CI; must pass |
| `./gradlew assembleDebug` | Build the debug APK |
| `./gradlew :app:jacocoTestReport` | Coverage report |
| `./gradlew :app:testDebugUnitTest --tests '<fully.qualified.Class>'` | Run one test class |
| `./gradlew connectedDebugAndroidTest --init-script .github/firebase-emulator.init.gradle` | Instrumented tests, with an emulator and the Firebase emulators running |
| `firebase emulators:exec --only auth,firestore,storage,functions --project demo-sharemate "npm --prefix functions test"` | Cloud Functions and rules tests |

Instrumented tests need the Firebase emulators started from the repository root:
`firebase emulators:start --only auth,firestore,storage,functions --project demo-sharemate-ci`.
On a fresh clone, run `npm --prefix functions install` first (for both the emulators and the
Functions tests), otherwise the Functions emulator cannot load the backend.
Without the `--init-script`, tests that call Cloud Functions reach the real project and fail.
Running them uninstalls the app from the emulator. CI uses an API 34 emulator; Espresso fails on
API 37 images, so use API 34 or 35 locally.

## Testing rules

- **All new code comes with unit tests**; new code needs more than 90% coverage, and the project
  keeps at least 95% line coverage with the Sonar quality gate passing.
- Test behaviour, not default values or implementation details. Cover the happy path, empty and
  invalid input, errors, offline and state transitions; test thresholds just below, at and just
  above the limit. A bug fix comes with a test that fails without the fix.
- Unit tests use fakes (a mock only to verify a call), never real Firebase or a live service.
- A Firestore repository change needs instrumented tests in `app/src/androidTest/` against the
  emulator. Text fields inside a dialog never become idle under Robolectric: put dialog UI tests
  in `androidTest/` (see `FridgeEditTest`).
- End-to-end tests (`MainUserFlowE2ETest`, `ReceiptToFridgeE2ETest`) cover the main flows across
  users; do not change them unless the flow changes.
- Never delete, disable or weaken a valid test to get a green build.

## Definition of done

- The feature works, matches its acceptance criteria and is reachable in the app, so someone can
  use it as a user would.
- New code has unit tests; `./gradlew check` and `./gradlew ktfmtCheck` pass, and
  `connectedDebugAndroidTest` passes when instrumented tests are affected.
- UI matches the M3 Figma; UI changes have a screenshot or recording in the PR.
- No new SonarCloud issue, CI green on the final commit.

## How to work

- Every change starts from a GitHub issue (a sub-issue of a `[US-n]` user story, with estimate,
  priority and assignee).
- Branch from `main`: `feature/<issue>-<short-name>`, `bugfix/<issue>-<short-name>`,
  `documentation/<issue>-<short-name>`.
- Make one **bounded, reviewable** change per PR (at most ~1000 added lines). If it sprawls across
  unrelated files, split it. Keep build and dependency changes in their own PR.
- Read the failing tests carefully and iterate until `./gradlew check` passes. Before blaming your
  change, check whether `main` itself is red.
- Stage only the files you changed; never `git add .` or `git add -A` (it can pull in local
  config like `local.properties`).
- Commit with an imperative subject of at most 50 characters, capitalized (e.g. `Add user
  authentication`). Add a body wrapped at 72 characters when the subject is not enough.
- PR titles use `feat(scope): ...`, `fix(scope): ...`, `docs(scope): ...`. Fill in every section of
  [`.github/pull_request_template.md`](.github/pull_request_template.md), with `Closes #<task>`,
  an assignee, a label, the current milestone and a reviewer.
- **Acknowledge your contributors** at the top of the file: credit the AI that wrote it with a
  `Co-authored-by` line. An AI agent is a contributor, so credit it.

## Agent workflow

Non-trivial work goes through four roles, each a separate agent run (or a human doing that step).
They are defined as Claude Code subagents in [`.claude/agents/`](.claude/agents) (`analyst.md`,
`developer.md`, `tester.md`, `reviewer.md`); the wiki page
[Agentic pipeline](https://github.com/ShareMate-Swent/sharemate/wiki/Agentic-pipeline) explains
how to run them.

1. **Analyst:** turns the issue or user story into a spec: goal, numbered acceptance criteria,
   files to change in `model/` and `ui/`, what must stay unchanged, repository interfaces needed,
   risks. Writes no code.
2. **Developer:** implements the smallest change that satisfies the spec, following this file.
   Runs `ktfmtFormat` and `assembleDebug`, reports what changed and what the tester should focus
   on. Does not commit.
3. **Tester:** writes unit (and, if needed, instrumented) tests from the acceptance criteria,
   checks the diff for security problems, runs `ktfmtFormat`, `check`, `ktfmtCheck` (and
   `connectedDebugAndroidTest` when relevant), and reports each command's real result.
4. **Reviewer:** reviews the diff against this file (see [Reviewing PRs](#reviewing-prs)) and
   writes a draft review for the human to read before anything is posted.

The human owns the branch plan, reads every diff, does the hand check in the app, commits and
opens the PR. Agents never post to GitHub, push, or merge unless the human asks explicitly, and
never report a check as passing if they did not run it.

## AI disclosure

- **Describe the AI's involvement** in every PR description: which agent/model was used, what it
  generated, what the author decided, what they checked, and what they checked **by hand** in the
  app on the final commit. "Ran the tests" is not a hand check. Never merge while it says
  "pending". Never leave AI usage undisclosed.
- Update the description (and the hand check) when a review changes the design.
- Keep the `Co-authored-by` credit in commits and at the top of AI-written files. Do not add agent
  signatures or run reports to PR descriptions.

## Reviewing PRs

- **Question the PR, do not summarise it.** The author already knows what the diff does. A review
  must challenge it: correctness, edge cases, error handling, missing or weak tests, architecture
  violations (MVVM, Firebase leaking into ViewModels), offline behaviour, security and simplicity.
- Read the linked issue and enough surrounding code to follow the real execution paths; check
  conflicts with what recently merged in `main`.
- **Comment inline** on the relevant lines of the diff for every concrete finding (bug, risk,
  question, suggestion). Do not put findings only in a general summary comment.
- Each inline comment states the problem, why it matters, and a proposed fix or a precise
  question. Label it: blocking, important, suggestion, nit or question.
- Use the overall review body only for a short verdict; never for a recap of the changes.
- If nothing is wrong, say what was checked and why it is sound, rather than restating the diff.
- Never approve while the hand check is pending or stale, and re-review after any push that
  follows an approval.

## Your role

You provide the goal, the context, the acceptance criteria and the permissions. The agent plans,
acts and observes. **You review the diff, and you own every line you submit.** "The agent wrote
it" is not a defence.
