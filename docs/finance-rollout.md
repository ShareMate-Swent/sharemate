# Finance rollout and callable retirement

Tracks [OP-23](https://github.com/ShareMate-Swent/sharemate/issues/590). Keep
`recordExpense` and `recordSettlement` available through the rollout and the
agreed cutoff for older app versions.

1. Verify the ledger rules and compatible reader from #584 and #585 against
   legacy `shares` records and new records with `authorId` and participants.
   Deploy the ledger rules first and check that the installed app still works
   through the existing callables. Record the rules revision and deployed
   Firebase project in #590.
2. Release the app that writes receipts and settlements directly (#587 and
   #588). Record the app version and its release channel in #590. Verify a
   shared receipt and a settlement on that version, including offline queueing,
   reconnection, and the resulting balances on a second device.
3. Upgrade a device with pending receipts created by the previous app. Check
   that confirmed inventory is preserved and that each receipt gets exactly
   one ledger entry, including a receipt already accepted by the old
   callable. Include a journal entry that names another household member as
   payer. The receipt migration currently uses `recordExpense` for that case.
   Before retirement, verify that the released app can recover it without
   that callable while preserving the original payer and allocation.
4. Verify that a debtor can still record and correct a debt through
   `recordManualDebt` and `changeManualDebt`, and verify creditor-entered
   debts through the agreed path in #606. Keep the two manual-debt functions
   and their shared helpers.
5. Agree with the team on the cutoff for older versions. Record the cutoff
   and device verification in #590. If rules deployment, release, or any
   verification fails, pause retirement with both callables still deployed.
6. After the cutoff and successful verification, review the remaining
   callable references in the client, functions, and tests. Remove
   `recordExpense` and `recordSettlement` and their unused adapters,
   handlers, and tests. Verify the rollout using targeted removal of those
   two functions. Record the outcome in #590 and update the finance entries
   in policy section 9 to match what shipped.
