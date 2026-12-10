// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.ui.unit.dp

/** Shared dimensions for the fridge header and controls. */
internal object FridgeLayout {
  val headerVerticalPadding = 16.dp
  val horizontalPadding = 16.dp
  val chipSpacing = 4.dp
  val controlsVerticalPadding = 12.dp
  val controlSpacing = 4.dp
  val iconSize = 18.dp
  val thumbnailSize = 44.dp
  val itemBadgeWidth = 100.dp
  val productContentSpacing = 2.dp
  val imageProgressSize = 24.dp
  /** How far a row must be dragged, when released, to mark its item as eaten or thrown away. */
  val swipeThreshold = 56.dp
  const val sortFilterWeight = 1.5f
  const val productTextMaxLines = 1
}
