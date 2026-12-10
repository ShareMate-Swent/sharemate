#### Description
<!-- Link the task and its user story. "Closes" only works on a PR that lands in main. -->
Closes #<task>. Refers to the user story #<n> (US-<n>).

<!-- What the PR does, from the user's point of view. Then the design choices a reviewer
should question (why this approach, what it changes for the rest of the app), the files
that change, and what the tests cover. Update this text whenever a review changes the design. -->

#### Type of changes
- [ ]  Bug(s) fixes
- [ ]  New Feature
- [ ]  Refactoring / Code cleaning
- [ ]  Documentation

#### Screenshots / Demonstration
<!-- Required for any UI change: a screenshot or a recording (a preview or a test capture is fine). -->

#### Checklist
- [ ] The code formatting is correct. (./gradlew ktfmtCheck)
- [ ] The tests pass locally. (`./gradlew check`; say which other tests you ran, e.g. `connectedDebugAndroidTest`)
- [ ] I verified that there are no warnings or errors in the console.

#### AI disclosure
<!-- Fill in every line, even if no AI was used (then write "No AI tool used").
Be specific: a reviewer must know which parts a human really looked at. -->
- **Tool:** <!-- e.g. Claude Code (Claude Opus 5.5), Codex, Copilot -->
- **What the AI wrote:** <!-- which code, tests, strings, docs -->
- **What I decided:** <!-- the design choices you made yourself, and what you changed in the AI's output -->
- **What I checked:** <!-- how you verified it beyond the CI: tests you ran, emulator checks, edge cases -->
- **What I checked by hand:** <!-- in the app, on the FINAL commit, as a user would: the steps you did and what you saw.
"Ran the tests" is not a hand check. Never merge while this says "pending" or "TODO". -->
