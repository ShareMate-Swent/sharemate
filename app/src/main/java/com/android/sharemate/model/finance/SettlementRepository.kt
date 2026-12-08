// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

/** Write boundary for reimbursing another member of a shared household. */
interface SettlementRepository {
  /** Queues a create-only reimbursement with a fresh client-generated ID and awaits acceptance. */
  suspend fun recordSettlement(settlement: Settlement): Settlement

  /**
   * Reconciles an uncertain creation by ID. Creates again only if the server confirms that the
   * document is missing and there is no pending write. An existing record counts as handed off even
   * while queued or after its payer voided it.
   */
  suspend fun retrySettlement(settlement: Settlement): Settlement

  /** Changes only the void marker on an existing reimbursement, subject to payer authorization. */
  suspend fun setSettlementVoided(settlement: Settlement, voided: Boolean)
}
