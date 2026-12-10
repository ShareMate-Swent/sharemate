<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# Finance rollout and callable retirement

Tracks [OP-23](https://github.com/ShareMate-Swent/sharemate/issues/590). Keep
`recordExpense` and `recordSettlement` available through the rollout and the
agreed cutoff for older app versions.

1. Verify the ledger rules and compatible reader from #584 and #585 against
   legacy `shares` records and new records with `authorId` and participants.
   Deploy the ledger rules first and check that the installed app still works
   through the existing callables. Record the rules revision and deployed
   Firebase project in #590.
2. Begin this step once #624, #640, #604, #643, and #708 are merged. Before
   releasing the app, use a targeted deploy for
   `recoverLegacyReceiptExpenseV1` (#640), `recordManualDebt`, the updated
   `changeManualDebt`, and the compatible `recordSettlement` from a revision
   that still exports both legacy callables. In a test household, record a
   direct settlement with the release candidate, then use the old app to pay
   the remaining debt through `recordSettlement`. Confirm the ledger
   includes both payments and that the direct payment locks earlier manual debts.
   Record the verified deployment revision in #590. Agree on the cutoff and user
   communication channel with the team before releasing the app. Use an admin
   account to create `financeOperations/legacyReceiptRecovery` with the agreed
   cutoff as an integer `inventoryCreatedBeforeMillis` in UTC epoch
   milliseconds, and record the value in #590. Recovery checks Firestore's
   creation time for the inventory marker. Until the setting is present, the
   new app keeps eligible legacy charges queued. Then release the app with
   direct receipt expense, settlement, and creditor debt writes. Record the
   app version and release channel in #590. Verify a shared receipt and a
   settlement on that version, including offline queueing, reconnection,
   and the resulting balances on a second device.
3. Upgrade a device with pending receipts created by the previous app. Check
   that confirmed inventory is preserved and that each receipt gets exactly
   one ledger entry, including a receipt already accepted by the old
   callable. Include a journal entry that names another household member as
   payer. Verify that the released app recovers it through the receipt
   service and preserves the original payer and allocation. Repeat this
   upgrade with the old expense callable absent in a test environment.
4. Follow the manual-debt decision in #623 and
   [policy §8.2](offline-online-policy.md#82-expenses-and-settlements-f1).
   Verify that a debtor can still record and correct a debt through
   `recordManualDebt` and `changeManualDebt`. Check that a request from a
   client older than #612, without `submitterId`, succeeds for the debtor
   and is rejected for the creditor. Verify that new creditor debts use the
   direct-write path in #643 and that a creditor can still correct a debt
   recorded before #587 with a `manual-debt-` ID through `changeManualDebt`.
   Use the [manual debt deployment check](#manual-debt-deployment-check) before
   signing off on the device test.
5. Before the cutoff configured in step 2, tell affected users the date
   and where to get the updated app. Ask them to sync pending writes and upgrade in place before
   the deadline. The app has no minimum-version prompt. After deletion,
   older versions treat the callables' `NOT_FOUND` as retryable. Receipt
   submissions keep retrying, and settlement submissions can stay pending
   without an upgrade message. Users should sync receipt inventory before
   the cutoff. Afterward, upgrading in place can still recover a pending
   charge when its inventory marker was created before the cutoff, or
   confirm a charge already in the ledger. If inventory first reaches
   Firestore at or after the cutoff, it is preserved and the legacy charge
   shows as refused. Check the ledger before asking the actual payer to
   record a replacement expense. Avoid widening the cutoff to recover an
   individual receipt.
   For a settlement still pending at upgrade, check the ledger before
   recording it again to avoid a duplicate. Record the cutoff, user
   notice, and device verification in #590. If a rollout or verification
   step fails before deletion, pause with both callables still deployed.
6. After the cutoff and successful verification, tag the compatible deployment
   revision verified in step 2, or a later verified revision that still has both
   exports and passes the same mixed-client check. Record the rollback tag in #590.
   Review the remaining references in the client, functions, and tests.
   Remove the two callable exports from `functions/index.js` and clean up
   code used only by those exports. Keep the shared `recordExpense` helper
   in `functions/expenses.js` for `recordManualDebt` and legacy receipt
   recovery. Keep `recordManualDebt`, `changeManualDebt`, `correctReceipt`,
   and `recoverLegacyReceiptExpenseV1` deployed for users who upgrade after
   the cutoff.

   In the following commands, replace `PROJECT_ID` with the Firebase project
   recorded in step 1. Delete the two deployed callables in `europe-west6`.

   ```sh
   firebase functions:delete recordExpense recordSettlement --region europe-west6 --project PROJECT_ID
   firebase functions:list --project PROJECT_ID
   ```

   Confirm both retired names are absent from the listing and the retained
   callables are still present. Verify that a current client can record a
   shared receipt and a settlement, that a debtor can record and correct a
   manual debt, and that an older pending receipt recovers on upgrade.
   Check that the ledger has one entry per successful operation.

   If deletion or verification fails, check out the rollback tag and redeploy
   both callable exports to the same project. Keep the updated
   `changeManualDebt` deployed so it continues to recognize direct settlements.

   ```sh
   firebase deploy --only functions:recordExpense,functions:recordSettlement --project PROJECT_ID
   ```

   Confirm both callables are listed in `europe-west6`. Verify that the old app
   can submit a receipt and repeat the mixed-client settlement check from step 2.
   Pause retirement and keep the callable exports in the deployment branch until
   the issue is fixed. Record the outcome in #590 and update the finance entries in
   [policy §9](offline-online-policy.md#9-known-gaps-to-align-with-this-policy)
   to match what shipped.

## Manual debt deployment check

The **You owe** flow needs `recordManualDebt` even after `recordExpense` is
retired. When the callable is missing, the app receives HTTP 404 and marks the
queued attempt as failed. The debt never reaches the household ledger. Legacy
manual debt corrections also need `changeManualDebt`.

On 10 December, Cloud Run returned HTTP 403 for the deployed `recordManualDebt`
before the request reached Firebase Auth, and the missing `changeManualDebt`
returned HTTP 404.

1. From the repository root on the approved release revision, set `PROJECT_ID`
   to the project from step 1 of the rollout. Run the check first.

   ```sh
   npm --prefix functions run verify:manual-debt -- "https://europe-west6-${PROJECT_ID}.cloudfunctions.net"
   ```

   Both endpoints should return Firebase's `UNAUTHENTICATED` response. The
   check sends no user data and writes nothing to the ledger. It reports the
   callable name and HTTP status when the status is unexpected.
2. If the check fails, confirm the project ID and region, then follow the
   relevant step for each callable:

   - **HTTP 403 from Cloud Run:** Check the deployed service's invocation
     access and restore the approved configuration so app requests can reach
     the callable. Keep the callable's Firebase sign-in requirement in place.
   - **HTTP 404:** Check whether the callable is deployed. If it is missing,
     deploy both callables from the approved revision using the command below.
     This also works on revisions that have retired the legacy finance exports.

   Investigate any other failure before proceeding.

   ```sh
   firebase deploy --only functions:recordManualDebt,functions:changeManualDebt --project "$PROJECT_ID"
   ```

3. After restoring invocation access or deploying, rerun the check and
   confirm both callables pass.

The check establishes reachability and authentication. The targeted rollout
from step 2 is required if the updated `changeManualDebt` has yet to be
deployed. The device test below verifies the correction behavior. In a test
household, use the released app to record a **You owe** debt, verify it from a
second member's account, then edit it before recording a payment. Reopen
Balances and check that the corrected amount persists. Record the results and
revision in #590.
Once the deployment is verified, check Balances and re-enter any missing debt
from a failed attempt. The app does not retry a finished 404 failure.
