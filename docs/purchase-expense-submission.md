<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
<!-- Co-authored-by: Claude <noreply@anthropic.com> -->
# Expense submission contract

How the expense of a shared receipt reaches the ledger. Inventory is saved first and
separately (`issue-141-inventory-save.md`); the expense follows it and never rolls it back.
Equal splitting is done by one shared function, in user id order (policy section 2.6).

## Write path

`FirestoreReceiptExpenseRepository.recordExpense` writes the expense of a receipt that the
signed-in user paid. It stores only the total and the participants; shares are computed on read.
One Firestore batch creates two documents:

- the expense at `households/{householdId}/expenses/{id}`, with `authorId == paidBy == uid` and
  `createdAt` set by `serverTimestamp()`;
- a marker at `users/{uid}/expenseSubmissions/{id}` that binds the operation to the household.

The total is positive and at most 100,000,000 cents (1,000,000 CHF). The payer need not
consume a share. This records a member's declared purchase; it is not proof of an external
payment. The `recordExpense` Cloud Function no longer exists.

Before the batch, the repository reads the expense and the marker. Both answers must come from
the server, with no pending write; a cached or pending answer stops the attempt with an
"outcome is pending" failure, and the batch is not sent. This is why a receipt saved offline
is not queued by the Firestore SDK (policy section 2.6).

- If the expense or the marker already exists for the same household, the operation is done
  and nothing is rewritten.
- If they exist for another household, or the marker belongs to an inventory-only entry, the
  attempt is refused as a conflict.
- A journaled receipt from an older app that names another member as payer is sent through the
  `recoverLegacyReceiptExpenseV1` callable, which keeps the original payer and shares.

## Retry

The save ViewModel keeps the reviewed payload, with its id, in the durable journal before the
first attempt. A transport failure, a cancellation or a pending answer is an unknown outcome:
the same id and payload are tried again after 5 s, doubling up to 60 s, and by the receipt sync
worker. A refusal by the rules is a rejected outcome: it waits for an explicit retry and never
creates a replacement expense. Neither a cancellation nor a rejection proves that an earlier
attempt did not commit, so a retry first looks for the committed expense. Recovery stays scoped
to the original authenticated account and household. Older inventory-only journal entries never
acquire an expense.

## Rules and limits

The Firestore rules accept the creation only from the authenticated author and payer, who must
be a household member, with member participants and a capped amount. Clients cannot write any
expense whose id begins `manual-debt-`. The cap limits input mistakes; it is not a bound on the
lifetime aggregate of ledger balances.

`functions/direct-receipt-rules.test.js` exercises these rules in the emulators, and
`FirestoreReceiptExpenseRepository` has unit tests for the pending, existing, conflict and legacy
payer cases.
