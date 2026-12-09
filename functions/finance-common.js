// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const USERS = "users";
const ITEMS = "items";
const EXPENSES = "expenses";
const SETTLEMENTS = "settlements";
const MANUAL_DEBT_CORRECTIONS = "manualDebtCorrections";
const LAST_MANUAL_DEBT_CORRECTION = "lastManualDebtCorrection";
// Household-level IDs of deleted manual debts, which can never be recorded again.
const MANUAL_DEBT_DELETIONS = "manualDebtDeletions";
const RECEIPT_BACKUPS = "receiptBackups";
const RECEIPT_CORRECTIONS = "receiptCorrections";
const RECEIPT_DELETIONS = "receiptDeletions";
const RECEIPT_ITEM_LINKS = "receiptItemLinks";
const EXPENSE_SUBMISSIONS = "expenseSubmissions";
const INVENTORY_SUBMISSIONS = "inventorySubmissions";
const INCLUDED_IN_EXPENSE = "includedInExpense";
const HOUSEHOLDS = "households";
const FINANCE_METADATA = "financeMetadata";
const SETTLEMENT_REVISION = "settlementRevision";
const LAST_EXPENSE_ID = "lastExpenseId";
const LAST_SETTLEMENT_ID = "lastSettlementId";
const CREATED_AT = "createdAt";
const VOIDED_AT = "voidedAt";
const LATEST_SETTLEMENT = "latestSettlement";
const RECORDED_AT = "recordedAt";
const LAST_RECEIPT_CORRECTION = "lastReceiptCorrection";
const LAST_RECEIPT_DELETION = "lastReceiptDeletion";
const SHARED_FRIDGE_TYPE = "SHARED";
const PRIVATE_FRIDGE_TYPE = "PRIVATE";
const MANUAL_DEBT_PREFIX = "manual-debt-";
const MAX_DOCUMENT_ID_BYTES = 1500;
const MAX_CENTS = 9_223_372_036_854_775_807n;

function isId(value) {
  return typeof value === "string" && value.trim().length > 0 &&
    !value.includes("/") && value !== "." && value !== ".." &&
    !/^__.*__$/.test(value) && Buffer.byteLength(value) <= MAX_DOCUMENT_ID_BYTES;
}

module.exports = {
  USERS, ITEMS, EXPENSES, RECEIPT_BACKUPS, RECEIPT_CORRECTIONS, RECEIPT_DELETIONS,
  RECEIPT_ITEM_LINKS, EXPENSE_SUBMISSIONS, INVENTORY_SUBMISSIONS, INCLUDED_IN_EXPENSE,
  HOUSEHOLDS, FINANCE_METADATA, SETTLEMENT_REVISION, LAST_EXPENSE_ID, LAST_SETTLEMENT_ID,
  CREATED_AT, VOIDED_AT,
  LATEST_SETTLEMENT, RECORDED_AT, LAST_RECEIPT_CORRECTION, LAST_RECEIPT_DELETION, SHARED_FRIDGE_TYPE, PRIVATE_FRIDGE_TYPE,
  MAX_CENTS, MANUAL_DEBT_PREFIX, SETTLEMENTS, MANUAL_DEBT_CORRECTIONS,
  LAST_MANUAL_DEBT_CORRECTION, MANUAL_DEBT_DELETIONS, isId,
};
