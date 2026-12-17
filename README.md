<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
<!-- Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com> -->
<!-- Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com> -->

# ShareMate

[Download the latest APK](https://github.com/ShareMate-Swent/sharemate/releases/latest/download/sharemate.apk)

Sharing a flat raises the same problems for most students: who bought what, who owes whom, what is
left in the fridge and what is about to expire. ShareMate gives a household one shared place for
this: a virtual fridge, receipt and barcode scanning that fills it, shared expenses and
settlements, recipe suggestions from what is in the fridge, and a household chat with incident
reports and push notifications. The app works offline and syncs when the connection returns.

## Contents

- [Design resources](#design-resources)
- [Features](#features)
- [Architecture](#architecture)
- [Repository structure](#repository-structure)
- [Setup](#setup)
- [Build and test](#build-and-test)
- [Contributing](#contributing)
- [Further documentation](#further-documentation)

## Design resources

- **Figma (M3):** [ShareMate – Mockups, M3](https://www.figma.com/design/uMFTyLKhCPxhzw0zugspWH/ShareMate-%E2%80%93-Mockups?node-id=545-4353).
  New screens are designed there first, then implemented.
- **Architecture diagram (M3):** [Excalidraw](https://excalidraw.com/#json=DgbjhlV1qWG1q4NkDbR4t,DWk6KgUYk0oOk24PuT_XNg).
  Earlier versions are kept in the wiki page
  [Excalidraw Architecture Diagram](https://github.com/ShareMate-Swent/sharemate/wiki/Excalidraw-Architecture-Diagram).
- **Epics and user stories:** [wiki](https://github.com/ShareMate-Swent/sharemate/wiki), with the
  [US index](https://github.com/ShareMate-Swent/sharemate/wiki/US-Index).

## Features

| Epic | What the user can do |
|---|---|
| E1 – Core experience | Sign up with email or Google, create or join a household with an invite code, manage a shared and a private fridge, edit, share, eat or discard items, offline. |
| E2 – Barcode scanning and shared expenses | Scan a product barcode (Open Food Facts) or a receipt (camera + on-device OCR), review the rows, add them to the fridge, record the expense, see balances and settle debts. |
| E3 – Recipe suggestions | Get recipes that use the fridge's items, those expiring soon first, with a detail view and explicit retry on failure. |
| E4 – Chat activity and notifications | Household chat, fridge activity badges and push notifications for new messages, items and receipts. |
| E5 – Incident reporting | Report an incident with a photo from the chat and alert the household. |

Requirements of the course and where they live:

- **Authentication and multiple users:** Firebase Auth (email/password and Google via Credential
  Manager), households shared between members.
- **Cloud services besides authentication:** Cloud Firestore, Cloud Storage, Cloud Functions and
  Cloud Messaging; external APIs are called from Cloud Functions (Gemini) or the app
  (Open Food Facts, Wikimedia Commons images).
- **Sensor:** the camera, through CameraX and ML Kit (barcode scanning and text recognition of
  receipts), plus photos for items and incidents.
- **Offline mode:** see [Offline and online policy](docs/offline-online-policy.md).

## Architecture

ShareMate is a single-module Android app in Kotlin with Jetpack Compose, following **MVVM**, with
a Firebase backend.

```
Compose screen  ──observes──▶  ViewModel  ──calls──▶  Repository interface
     (ui/)                       (ui/)                    (model/)
                                                              │
                                              Firebase / local implementation
                                                         (model/)
                                                              │
                                     Firestore · Storage · Functions · FCM · Auth
```

- **UI layer (`ui/`):** one package per feature. Screens are stateless composables that receive a
  UI state and callbacks; the ViewModel next to them owns the state as a `StateFlow`.
- **ViewModels never import Firebase.** They depend only on repository interfaces, so they are unit
  tested with fakes. This rule is enforced in review (see [AGENTS.md](AGENTS.md)).
- **Data layer (`model/`):** for each feature an interface (`ItemRepository`, `ChatRepository`,
  ...) and its Firebase implementation (`FirebaseItemRepository`, ...). Firebase code lives only
  here.
- **Dependency wiring:** there is no DI framework. App-scoped objects (sync status, food catalog,
  image selector, notification preferences) are created in
  [`ShareMateApplication`](app/src/main/java/com/android/sharemate/ShareMateApplication.kt);
  repositories are created lazily in
  [`MainActivity`](app/src/main/java/com/android/sharemate/MainActivity.kt), which builds most
  ViewModels with `viewModel(factory = ...)` and passes them to the screens. A few feature routes
  (receipts, balances, incident photos) build their own ViewModels from the repositories they
  receive.
- **Navigation:** [`ui/navigation`](app/src/main/java/com/android/sharemate/ui/navigation) holds the
  routes, the bottom bar, deep links (used by notifications) and the per-tab graphs.
  `AuthHouseholdGate` (in `ui/household`) decides between sign-in, household setup and the app.
- **Offline and sync:** reads come from the Firestore local cache and writes are queued by the SDK.
  `model/sync` tracks pending writes and network state and drives the offline/syncing banner.
  Work that needs Storage or a callable (receipt uploads, manual debts) is queued with WorkManager
  (`model/staging`, `WorkManagerManualDebtQueue`) and replayed with the same id, so a retry never
  repeats work.
- **Backend (`functions/`):** Node.js 22 Cloud Functions in `europe-west6`: recipe suggestions and
  details (Gemini), finance callables (manual debts, receipt
  corrections and deletion), household push notifications and cleanup after a household is
  deleted. See [functions/README.md](functions/README.md).
- **Security rules:** [`firestore.rules`](firestore.rules) and [`storage.rules`](storage.rules)
  are written per resource. Shared household data (shared items, receipts, expenses, chat,
  incidents and their photos) is limited to current household members, and a member's public
  profile to the people who share a household with them. Personal items, account settings, push
  tokens, receipt drafts and avatars are limited to their owner. A signed-in user can look up an
  invite code they already know before joining, but cannot list codes. The rules are tested
  against the emulator.

## Repository structure

```
app/src/main/java/com/android/sharemate/
├── MainActivity.kt, ShareMateApplication.kt   entry points and dependency wiring
├── model/          data layer: one package per feature (auth, household, item, receipt,
│                   finance, recipes, chat, incident, barcode, ocr, image, sync, staging, ...)
├── ui/             screens and ViewModels, one package per feature, plus navigation,
│                   components (shared widgets) and theme
├── notifications/  local notifications and push handling
└── resources/      C.kt: test tags shared by screens and tests
app/src/test/         unit and Robolectric tests (run by ./gradlew check)
app/src/androidTest/  instrumented and end-to-end tests (emulator + Firebase emulator)
functions/            Cloud Functions and their tests
docs/                 design notes for the harder parts (see below)
.github/              CI workflow, PR template, CI emulator and signing setup
```

## Setup

**Requirements**

- Android Studio (recent stable), JDK 17
- Android SDK 34 (`compileSdk`/`targetSdk` 34, `minSdk` 28)
- For instrumented tests and Cloud Functions: Node.js 22 and the Firebase CLI, in the version the CI
  uses (`npm install -g firebase-tools@15.40.0`). Do not install the latest one: since firebase-tools
  16 the emulators need a JDK 25, while the project builds on JDK 17. The version is
  `FIREBASE_TOOLS_VERSION` in `.github/workflows/ci.yml`; change both together.

**Run the app**

1. Clone the repository and open it in Android Studio. `local.properties` (with your `sdk.dir`) is
   created by Android Studio; never commit it.
2. `app/google-services.json` is committed, so the app connects to the team's Firebase project
   without extra setup.
3. Run the `app` configuration on an emulator or a phone (API 28+). Use an emulator image with
   Google Play services for Google sign-in and push notifications.
4. Google sign-in only works if the SHA-1 fingerprint of the certificate that signed the build is
   registered in Firebase. A local debug build is signed with your own debug keystore: get its
   SHA-1 with `./gradlew signingReport` and ask a team member with access to the Firebase project
   to add it under **Project settings → Your apps → Android app**. Without it, sign-in fails with
   a developer error; use the CI-signed APK below to test sign-in instead.

To install the release build instead, download the
[latest APK](https://github.com/ShareMate-Swent/sharemate/releases/latest/download/sharemate.apk).
It is built and signed by the CI on every push to `main`
(see [CI Google Sign-In](.github/CI-GOOGLE-SIGN-IN.md) for the signing key).

## Build and test

| Command | What it does |
|---|---|
| `./gradlew assembleDebug` | Build the debug APK |
| `./gradlew check` | Unit tests (JVM and Robolectric) and Android lint |
| `./gradlew ktfmtCheck` / `./gradlew ktfmtFormat` | Check / apply Kotlin formatting |
| `./gradlew jacocoTestReport` | Coverage report |
| `./gradlew connectedDebugAndroidTest` | Instrumented and end-to-end tests (see below) |

**Instrumented tests** need an Android emulator (API 34 as in CI; API 35 also works) and the
Firebase emulators. From the repository root:

```bash
npm --prefix functions install
firebase emulators:start --only auth,firestore,storage,functions --project demo-sharemate-ci
```

Then, in another terminal:

```bash
./gradlew connectedDebugAndroidTest --init-script .github/firebase-emulator.init.gradle
```

The init script points the test build at the `demo-sharemate-ci` emulator project; without it,
tests that call Cloud Functions reach the real project and fail. Running instrumented tests
uninstalls the app from the emulator.

**Cloud Functions tests** (install the Functions dependencies once after cloning):

```bash
npm --prefix functions install
firebase emulators:exec --only auth,firestore,storage,functions --project demo-sharemate "npm --prefix functions test"
```

**CI** ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs on every PR and on `main`:
`check`, `ktfmtCheck`, the Functions tests, the instrumented tests on an API 34 emulator, coverage,
SonarCloud analysis and, on `main`, a signed APK published as a GitHub release.

## Contributing

The full rules for humans and AI agents are in [AGENTS.md](AGENTS.md). In short:

1. **Pick a task.** Every task is a GitHub issue, a sub-issue of a `[US-n]` user story, with an
   estimate, a priority and an assignee on the Scrum board.
2. **Branch** from `main`: `feature/<issue>-<short-name>`, `bugfix/<issue>-<short-name>`,
   `documentation/<issue>-<short-name>`.
3. **Code** within the architecture: MVVM, no Firebase in ViewModels, new code comes with unit
   tests, UI changes match the Figma.
4. **Commit** with a capitalized imperative subject of at most 50 characters, and stage only your
   files (never `git add .`). Credit the AI with a `Co-authored-by` line in commits and at the top
   of files it wrote.
5. **Before opening the PR**, run `./gradlew check` and `./gradlew ktfmtCheck`, and
   `connectedDebugAndroidTest` when your change touches instrumented tests.
6. **Open a PR** of one bounded change. The description is pre-filled from
   [`.github/pull_request_template.md`](.github/pull_request_template.md); fill in every section:
   - **Description:** `Closes #<task>`, the user story, what changes for the user, the design
     choices a reviewer should question, and what the tests cover. Update it when a review changes
     the design.
   - **Screenshots / Demonstration:** required for every UI change.
   - **Checklist:** the commands you actually ran.
   - **AI disclosure** (required): the tool and model, what the AI wrote, what you decided, what
     you checked, and what you checked **by hand** in the app on the final commit. Do not merge
     while the hand check says "pending".
7. **Review.** Every PR needs an approving review on its final version. Reviewers question the PR
   rather than summarise it and comment inline (see
   [AGENTS.md › Reviewing PRs](AGENTS.md#reviewing-prs) and the
   [course guidelines](https://github.com/swent-epfl/public/blob/main/project/README.md#reviewing-code)).
   Merge only with CI green and no new Sonar issue.

## Further documentation

Design notes for the harder parts of the code, in [`docs/`](docs):

- [Offline and online policy](docs/offline-online-policy.md): conflict resolution, pending and
  rejected writes, what is blocked offline.
- Receipts and purchases: [purchase review](docs/purchase-review.md),
  [expense submission](docs/purchase-expense-submission.md),
  [purchase recovery](docs/purchase-recovery.md),
  [receipt Firestore deployment](docs/receipt-firestore-deployment.md).
- Finance: [finance rollout runbook](docs/finance-rollout.md).
- Recipes: [ingredients](docs/issue-339-recipe-ingredients.md),
  [details](docs/issue-346-recipe-details.md),
  [failure and recovery](docs/issue-347-recipe-recovery.md),
  [ingredient normalization](docs/recipes/ingredient-normalization-v1.md),
  [Gemini privacy](docs/recipes/gemini-privacy.md),
  [food catalog](docs/recipes/food-catalog-v1.md).
- Photos: [personal photo storage](docs/personal-photo-storage.md).
- Items: [item repository](docs/issue-17-item-repository.md),
  [inventory save](docs/issue-141-inventory-save.md).

**User pseudos.** Use `PseudoRepository.setPseudo` to create or change a pseudo. Claims are
normalized for case and outer whitespace, so two users cannot claim the same name with different
casing. Names already in Firebase Auth or public profiles are not reserved automatically. The
repository updates `profiles/{uid}.displayName` and keeps the other public fields; household
members can read public profiles but not the private user document. A profile without a pseudo
appears as "Unknown member".
