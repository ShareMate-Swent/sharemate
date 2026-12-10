// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

/** Stable semantics shared by the dashboard, exit dialog and their tests. */
object ReceiptDashboardTestTags {
  /** Receipt timeline and its pagination action. */
  const val HISTORY_LIST = "receipt_history_list"
  const val VIEW_MORE = "receipt_view_more"
  /** Exit dialog actions and secondary-page navigation. */
  const val SAVE_DRAFT = "receipt_save_draft"
  const val DISCARD = "receipt_discard"
  /** Explains in the exit dialog why the receipt could not be saved or discarded. */
  const val EXIT_ERROR = "receipt_exit_error"
  const val BACK = "receipt_back"
  /** Card that starts a receipt scan. */
  const val SCAN = "receipt_scan"
  /** Banner shown when a receipt change could not be saved. */
  const val EDIT_ERROR = "receipt_edit_error"
  /** Retries the failed receipt change. */
  const val RETRY = "receipt_retry"
  /** Retry inside the banner shown when receipt updates from the household are unavailable. */
  const val SYNC_RETRY = "receipt_sync_retry"
  /** The icon and message shown when the selected filter has no receipts. */
  const val EMPTY = "receipt_empty"
  /** The hint under the message of an empty filter. */
  const val EMPTY_HINT = "receipt_empty_hint"
  /** Selects the all, saved or drafts filter chip by index. */
  fun filter(index: Int) = "receipt_filter_$index"
  /** Opens the retained receipt with this identity. */
  fun card(id: String) = "receipt_card_$id"
}
